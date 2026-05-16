/**
 * POST /api/condense
 * Body: { url: string }
 * Header: Authorization: Bearer <firebase_id_token>
 */

const admin = require("firebase-admin");
const { JSDOM } = require("jsdom");
const { Readability } = require("@mozilla/readability");
const OpenAI = require("openai");
const crypto = require("crypto");
let waitUntil = null;
try { waitUntil = require("@vercel/functions").waitUntil; } catch (_) { /* local dev */ }

const NIM_BASE_URL = "https://integrate.api.nvidia.com/v1";
const NIM_MODEL = "openai/gpt-oss-20b";
const GROQ_BASE_URL = "https://api.groq.com/openai/v1";
const GROQ_MODEL = "llama-3.3-70b-versatile";
const PROMPT_VERSION = "v11-tags-metrics-2026-05-14";  // bump to invalidate all cached summaries
const DAILY_LIMIT = 50;
const MAX_HTML_BYTES = 2_500_000;
const FETCH_TIMEOUT_MS = 15_000;
const MIN_TEXT_CHARS = 600;          // anything shorter = suspect extraction
const MAX_TEXT_CHARS = 60_000;

if (!admin.apps.length) {
  admin.initializeApp({
    credential: admin.credential.cert({
      projectId: process.env.FIREBASE_PROJECT_ID,
      clientEmail: process.env.FIREBASE_CLIENT_EMAIL,
      privateKey: (process.env.FIREBASE_PRIVATE_KEY || "").replace(/\\n/g, "\n"),
    }),
  });
}
const db = admin.firestore();

const sha256 = (s) => crypto.createHash("sha256").update(s).digest("hex");

function normalizeUrl(raw) {
  const u = new URL(raw);
  ["utm_source","utm_medium","utm_campaign","utm_term","utm_content","fbclid","gclid","ref","ref_src"]
    .forEach((k) => u.searchParams.delete(k));
  u.hash = "";
  return u.toString();
}

const USER_AGENTS = [
  // Desktop Chrome
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
  // iPhone Safari
  "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1",
  // Googlebot (some sites whitelist for SEO)
  "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)",
];

async function fetchOnce(url, ua) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), FETCH_TIMEOUT_MS);
  try {
    const res = await fetch(url, {
      signal: ctl.signal,
      redirect: "follow",
      headers: {
        "User-Agent": ua,
        "Accept": "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8",
        "Accept-Language": "en-US,en;q=0.9",
        "Accept-Encoding": "gzip, deflate, br",
        "Sec-Ch-Ua": '"Chromium";v="124", "Google Chrome";v="124"',
        "Sec-Ch-Ua-Mobile": "?0",
        "Sec-Ch-Ua-Platform": '"macOS"',
        "Sec-Fetch-Dest": "document",
        "Sec-Fetch-Mode": "navigate",
        "Sec-Fetch-Site": "none",
        "Sec-Fetch-User": "?1",
        "Upgrade-Insecure-Requests": "1",
      },
    });
    const buf = Buffer.from(await res.arrayBuffer());
    return { status: res.status, ok: res.ok, html: buf.toString("utf8"), size: buf.length, contentType: res.headers.get("content-type") || "" };
  } finally {
    clearTimeout(t);
  }
}

async function fetchHtml(url) {
  let lastErr;
  for (const ua of USER_AGENTS) {
    try {
      const r = await fetchOnce(url, ua);
      console.log(`fetch ua=${ua.slice(0, 30)}... status=${r.status} size=${r.size} type=${r.contentType}`);
      if (r.size > MAX_HTML_BYTES) throw new Error(`page too large (${r.size} bytes)`);
      if (r.ok && r.html.length > 1000) return r.html;
      // some sites return 200 with bot-blocking stub; if body is suspiciously short, keep trying
      if (r.ok) console.warn(`thin response from ua=${ua.slice(0, 20)}, size=${r.size}, will try next UA`);
      lastErr = new Error(`status ${r.status}, size ${r.size}`);
    } catch (e) {
      console.error(`fetch err ua=${ua.slice(0, 20)}: ${e.message}`);
      lastErr = e;
    }
  }
  throw lastErr || new Error("all fetch attempts failed");
}

function readabilityExtract(html, url) {
  try {
    const dom = new JSDOM(html, { url });
    const article = new Readability(dom.window.document).parse();
    if (!article || !article.textContent) return null;
    const text = article.textContent.replace(/\s+/g, " ").trim();
    if (text.length < MIN_TEXT_CHARS) return { title: article.title || "", text, weak: true };
    return { title: article.title || "", text, weak: false };
  } catch (e) {
    console.error("readability failed:", e.message);
    return null;
  }
}

/** Compute how much of an element's text is inside <a> tags (0-1). High = nav/related/footer. */
function linkDensity(el) {
  const total = (el.textContent || "").length;
  if (total < 30) return 0;
  let linked = 0;
  el.querySelectorAll("a").forEach(a => { linked += (a.textContent || "").length; });
  return linked / total;
}

/** Last-resort: strip noise tags, prune high-link-density blocks, take visible body text. */
function rawHtmlExtract(html, url) {
  try {
    const dom = new JSDOM(html, { url });
    const doc = dom.window.document;
    const titleEl = doc.querySelector("title") || doc.querySelector("h1");
    const title = (titleEl?.textContent || "").trim();

    // Remove standard noise
    doc.querySelectorAll("script, style, noscript, nav, header, footer, aside, form, iframe, svg, button").forEach(n => n.remove());

    // Pick best article container
    const candidates = Array.from(doc.querySelectorAll("article, main, [role=main], #content, .content, .post, .entry-content"));
    let target = candidates.sort((a, b) => (b.textContent?.length || 0) - (a.textContent?.length || 0))[0] || doc.body;

    // Universal pruning: drop high-link-density blocks (Related Posts / recirculation / nav cruft).
    // This catches "Related: <headline> By Author" boilerplate on ANY site.
    target.querySelectorAll("div, section, ul, ol").forEach(el => {
      const ld = linkDensity(el);
      const len = (el.textContent || "").length;
      // Drop blocks that are 40%+ links AND have meaningful size (avoids killing inline links in body)
      if (len > 80 && ld > 0.4) el.remove();
    });

    const text = (target?.textContent || "").replace(/\s+/g, " ").trim();
    if (!text) return null;
    return { title, text };
  } catch (e) {
    console.error("raw html extract failed:", e.message);
    return null;
  }
}

function extractTitleFromHtml(html) {
  const m = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  if (!m) return "";
  return m[1].replace(/\s+/g, " ").trim();
}

/**
 * Detect content that's a quiz, poll, sidebar widget, or non-article block.
 * Embedded interactive widgets confuse Readability into picking them as "main article".
 */
/** Remove common in-article noise: quizzes, newsletter signups, "related article" promos, author bio. */
function scrubBoilerplate(input) {
  let t = input;
  // Quiz widget block — from "N Questions · Test Your Knowledge" to "Challenge Complete/See My Score"
  t = t.replace(/\b\d+\s*Questions?\s*[·•]?\s*Test Your Knowledge[\s\S]*?(?:Challenge Complete[^.]*?Try Again|See My Score[^.]*?Try Again)/gi, " ");
  // Catch-all: long chain of Question/Correct!/Not quite patterns
  t = t.replace(/(?:\b\d+\s*\/\s*\d+\b[\s\S]{10,1200}?\bCorrect!\s[\s\S]{10,800}?(?:Continue|See My Score)){2,}/gi, " ");
  // Newsletter signup blocks
  t = t.replace(/Newsletter:[\s\S]{0,80}?\b(?:Subscribing to the newsletter|Get Updates)[\s\S]{0,500}?(?:unsubscribe anytime|Privacy Policy)\.?/gi, " ");
  t = t.replace(/Subscribing to the newsletter[\s\S]{0,600}?(?:unsubscribe anytime|Privacy Policy)\.?/gi, " ");
  // Sign-in / paywall prompts (don't strip in paywall articles entirely — short patterns only)
  t = t.replace(/\bSign in to your [\w\s]{1,30} account\b/gi, " ");
  // "Related: <headline> Posts N By Author" recirculation blocks
  t = t.replace(/\bRelated\s+[^.]{15,250}?\bPosts?\s+\d+\s+By\s+[A-Z][a-z]+\s+[A-Z][a-z]+\b/g, " ");
  // Author byline at very top: "By Firstname Lastname Published Month DD, YYYY ..."
  t = t.replace(/^By\s+[A-Z][a-z]+(?:\s+[A-Z][a-z]+){1,3}\s+Published\s+[A-Z][a-z]+\s+\d{1,2},\s*\d{4}[\s\S]{0,600}?(?=[A-Z][a-z]+\s+is\s+|\.\s+[A-Z][a-z]+\s+[A-Z]|For\s+a\s+|The\s+|If\s+|When\s+|It\s+|Most\s+)/, " ");
  // "When he's/she's not procrastinating..." pattern (author bio middle)
  t = t.replace(/When\s+(?:he|she|they)['']s\s+not\s+\w+[^.]{10,300}\./gi, " ");
  // Collapse whitespace
  t = t.replace(/\s+/g, " ").trim();
  return t;
}

function quizMarkerScore(text) {
  if (!text) return 0;
  const head = text.slice(0, 2000).toLowerCase();
  const patterns = [
    /\bquestion\s+\d/, /\bcorrect!/, /\bnot quite\.?\b/, /\btrivia\b/,
    /\bquiz\b/, /\btest your knowledge\b/, /\bbegin\s+which\b/,
    /\b\d+\s+questions?\b.*\bknowledge\b/, /\b(option\s+[abcd])\b/,
  ];
  let hits = 0;
  for (const p of patterns) if (p.test(head)) hits++;
  return hits;
}

async function extractArticle(url) {
  let rawHtml = null;
  try {
    rawHtml = await fetchHtml(url);
  } catch (e) {
    console.error("all direct fetches failed:", e.message);
  }

  if (!rawHtml) {
    const err = new Error("Could not fetch page");
    err.code = 502;
    throw err;
  }

  // Run BOTH extractors, score, pick best
  const candidates = [];
  const ra = readabilityExtract(rawHtml, url);
  if (ra && ra.text) {
    const quiz = quizMarkerScore(ra.text);
    candidates.push({ kind: "readability", title: ra.title || "", text: ra.text, quiz, score: ra.text.length * (quiz >= 2 ? 0.15 : 1.0) });
  }
  const rw = rawHtmlExtract(rawHtml, url);
  if (rw && rw.text) {
    const quiz = quizMarkerScore(rw.text);
    candidates.push({ kind: "raw-html", title: rw.title || "", text: rw.text, quiz, score: rw.text.length * (quiz >= 2 ? 0.15 : 1.0) });
  }

  candidates.sort((a, b) => b.score - a.score);
  console.log(`candidates: ${candidates.map(c => `${c.kind}(len=${c.text.length} quiz=${c.quiz} score=${Math.round(c.score)})`).join(", ")}`);

  const best = candidates[0];
  if (!best || best.text.length < 200) {
    const err = new Error("Could not extract article text (paywall or non-article page?)");
    err.code = 400;
    throw err;
  }

  let title = best.title;
  const beforeLen = best.text.length;
  let text = scrubBoilerplate(best.text);
  const afterLen = text.length;
  console.log(`scrub: ${beforeLen} -> ${afterLen} chars (-${beforeLen - afterLen})`);
  const via = best.kind;

  // Title fallback: <title> tag if extractor gave nothing
  if (!title || title === "Untitled") {
    const t = extractTitleFromHtml(rawHtml);
    if (t) title = t;
  }

  text = text.slice(0, MAX_TEXT_CHARS);
  if (!title) title = "Untitled";
  const favicon = `https://www.google.com/s2/favicons?domain=${new URL(url).hostname}&sz=64`;
  console.log(`extract via=${via} len=${text.length} title="${title.slice(0,80)}"`);
  console.log(`first 400 chars: ${text.slice(0, 400)}`);
  return { title, text, favicon, via };
}

const ALLOWED_TAGS = ["ai", "tech", "gaming", "finance", "healthcare", "science", "business", "politics", "entertainment", "sports", "lifestyle", "education", "other"];

const SUMMARY_SYS_PROMPT = [
  "You output STRICT JSON with keys `nuke`, `tldr`, `brief`, `tags`. Nothing else.",
  "",
  "READ THE ARTICLE. Identify the author's thesis.",
  "",
  "MANDATORY ENTITY PRESERVATION: every named product, person, place, number, model, tool, framework, company, or specific noun in the article MUST appear in the brief, and the most important 1-2 in the nuke/tldr. Generic summaries are failures.",
  "",
  "- `nuke`: 1 sentence, ≤20 words. The single sharpest thesis statement, naming the key entities. Never write a vague headline like 'AI agents will transform X' — name what specifically.",
  "- `tldr`: 1-2 sentences, ≤40 words. Thesis + the supporting reasons or specifics, with at least 2 named entities/numbers.",
  "- `brief`: ~120 words. Thesis first, then ALL the specifics the author cited (products, models, numbers, names), then why it matters.",
  "- `tags`: an array of 1 or 2 strings chosen ONLY from this fixed set: " + ALLOWED_TAGS.join(", ") + ". Pick the broadest matching categories. Do not invent new tags.",
  "",
  "Hard rules:",
  "- Never start with 'The article', 'This piece', 'The post'.",
  "- If you find yourself writing a generic noun phrase, replace it with the specific entity from the article.",
  "- Never hallucinate. Pull only from the provided text.",
  "- If the text appears to be a paywall teaser, say so in `brief`.",
  "",
  "BAD: 'Qwen 2.5 is a suitable local LLM for smart homes.' (no Claude, no NAS, no specifics)",
  "GOOD: 'Author argues local Qwen 2.5 on a Ugreen NAS beats cloud Claude for smart-home automation due to privacy and cost.'",
].join("\n");

function sanitizeTags(raw) {
  if (!Array.isArray(raw)) return ["other"];
  const cleaned = raw
    .map(t => String(t || "").toLowerCase().trim())
    .filter(t => ALLOWED_TAGS.includes(t));
  const unique = [...new Set(cleaned)].slice(0, 2);
  return unique.length ? unique : ["other"];
}

async function callProvider({ apiKey, baseURL, model, sys, user }) {
  const client = new OpenAI({ apiKey, baseURL });
  const resp = await client.chat.completions.create({
    model,
    temperature: 0.2,
    response_format: { type: "json_object" },
    messages: [
      { role: "system", content: sys },
      { role: "user", content: user },
    ],
  });
  const raw = resp.choices?.[0]?.message?.content || "{}";
  const parsed = JSON.parse(raw);
  if (!parsed.nuke || !parsed.tldr || !parsed.brief) {
    throw new Error("Model returned incomplete summary");
  }
  return {
    nuke: String(parsed.nuke).trim(),
    tldr: String(parsed.tldr).trim(),
    brief: String(parsed.brief).trim(),
    tags: sanitizeTags(parsed.tags),
  };
}

async function summarize({ title, text, url }) {
  const user = `TITLE: ${title}\nURL: ${url}\n\nARTICLE:\n${text}`;

  // Primary: Groq (fast)
  if (process.env.GROQ_API_KEY) {
    try {
      const t0 = Date.now();
      const out = await callProvider({
        apiKey: process.env.GROQ_API_KEY, baseURL: GROQ_BASE_URL, model: GROQ_MODEL,
        sys: SUMMARY_SYS_PROMPT, user,
      });
      console.log(`SUMMARIZE provider=groq model=${GROQ_MODEL} ms=${Date.now() - t0}`);
      return out;
    } catch (e) {
      console.error(`groq failed, falling back to NIM: ${e.message}`);
    }
  }

  // Fallback: NIM
  if (process.env.NIM_API_KEY) {
    const t0 = Date.now();
    const out = await callProvider({
      apiKey: process.env.NIM_API_KEY, baseURL: NIM_BASE_URL, model: NIM_MODEL,
      sys: SUMMARY_SYS_PROMPT, user,
    });
    console.log(`SUMMARIZE provider=nim model=${NIM_MODEL} ms=${Date.now() - t0}`);
    return out;
  }

  throw new Error("No inference provider configured");
}

async function checkQuota(uid) {
  const day = new Date().toISOString().slice(0, 10);
  const ref = db.doc(`users/${uid}/quota/${day}`);
  await db.runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const count = snap.exists ? (snap.data().count || 0) : 0;
    if (count >= DAILY_LIMIT) {
      const e = new Error(`Daily limit (${DAILY_LIMIT}) reached`);
      e.code = 429;
      throw e;
    }
    tx.set(ref, { count: count + 1, updatedAt: admin.firestore.FieldValue.serverTimestamp() }, { merge: true });
  });
}

module.exports = async (req, res) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Authorization, Content-Type");
  if (req.method === "OPTIONS") return res.status(204).end();
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });

  try {
    const authz = req.headers["authorization"] || "";
    const m = authz.match(/^Bearer (.+)$/);
    if (!m) return res.status(401).json({ error: "Missing bearer token" });
    let decoded;
    try {
      decoded = await admin.auth().verifyIdToken(m[1]);
    } catch (e) {
      console.error("verifyIdToken failed:", e.message);
      return res.status(401).json({ error: `Token invalid: ${e.message}` });
    }
    const uid = decoded.uid;

    const raw = (req.body?.url || "").trim();
    const forceRefresh = req.body?.refresh === true;
    if (!raw) return res.status(400).json({ error: "url required" });
    let url;
    try { url = normalizeUrl(raw); } catch { return res.status(400).json({ error: "invalid url" }); }
    const urlHash = sha256(url);

    const cacheRef = db.doc(`summaries/${urlHash}`);
    if (!forceRefresh) {
      const cached = await cacheRef.get();
      if (cached.exists && cached.data().nuke && cached.data().promptVersion === PROMPT_VERSION) {
        const d = cached.data();
        console.log(`CACHE HIT url=${url} via=${d.extractVia || "?"}`);
        return res.status(200).json({
          urlHash, url, title: d.title, favicon: d.favicon,
          nuke: d.nuke, tldr: d.tldr, brief: d.brief,
          tags: d.tags || ["other"],
          originalChars: d.originalChars || 0,
          originalWords: d.originalWords || 0,
          condenseMs: d.condenseMs || 0,
          cached: true,
        });
      }
      console.log(`CACHE MISS url=${url} (existed=${cached.exists}, hadVersion=${cached.exists ? cached.data().promptVersion : "n/a"})`);
    } else {
      console.log(`FORCE REFRESH url=${url}`);
    }

    await checkQuota(uid);

    const tExtractStart = Date.now();
    const { title, text, favicon, via } = await extractArticle(url);
    const tExtract = Date.now() - tExtractStart;

    const tNimStart = Date.now();
    const { nuke, tldr, brief, tags } = await summarize({ title, text, url });
    const tNim = Date.now() - tNimStart;
    const condenseMs = tExtract + tNim;
    const originalChars = text.length;
    const originalWords = text.split(/\s+/).filter(Boolean).length;
    console.log(`TIMING extract=${tExtract}ms inference=${tNim}ms total=${condenseMs}ms chars=${originalChars} tags=${tags.join(",")}`);

    // Background cache write — don't block response. waitUntil keeps function alive on Vercel.
    const writePromise = cacheRef.set({
      url, urlHash, title, favicon,
      domain: new URL(url).hostname,
      nuke, tldr, brief, tags,
      originalChars, originalWords, condenseMs,
      extractVia: via,
      generatedAt: admin.firestore.FieldValue.serverTimestamp(),
      promptVersion: PROMPT_VERSION,
    }).catch((e) => console.error("background cache write failed:", e.message));
    if (waitUntil) waitUntil(writePromise);

    return res.status(200).json({
      urlHash, url, title, favicon, nuke, tldr, brief, tags,
      originalChars, originalWords, condenseMs, cached: false,
    });
  } catch (e) {
    console.error(e);
    const status = (Number.isInteger(e.code) && e.code >= 400 && e.code < 600) ? e.code : 500;
    return res.status(status).json({ error: e.message || "internal" });
  }
};
