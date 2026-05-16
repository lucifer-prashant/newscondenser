/**
 * Condense — Firebase Cloud Function
 *
 * Callable function `condense({ url })` →
 *   1. Validates auth + URL
 *   2. Enforces per-user daily rate limit
 *   3. Returns cached summary from `summaries/{urlHash}` if present
 *   4. Otherwise: fetch HTML → Readability → NIM (gpt-oss-120b) → cache → return
 *
 * Secrets:
 *   firebase functions:secrets:set NIM_API_KEY
 */

const { onCall, HttpsError } = require("firebase-functions/v2/https");
const { defineSecret } = require("firebase-functions/params");
const { setGlobalOptions } = require("firebase-functions/v2");
const logger = require("firebase-functions/logger");
const admin = require("firebase-admin");
const { JSDOM } = require("jsdom");
const { Readability } = require("@mozilla/readability");
const OpenAI = require("openai");
const crypto = require("crypto");

admin.initializeApp();
setGlobalOptions({ region: "us-central1", maxInstances: 10 });

const NIM_API_KEY = defineSecret("NIM_API_KEY");
const NIM_BASE_URL = "https://integrate.api.nvidia.com/v1";
const NIM_MODEL = "openai/gpt-oss-120b";

const DAILY_LIMIT = 50;
const MAX_HTML_BYTES = 2_500_000; // 2.5 MB
const FETCH_TIMEOUT_MS = 15_000;

const db = () => admin.firestore();

const sha256 = (s) => crypto.createHash("sha256").update(s).digest("hex");

function normalizeUrl(raw) {
  const u = new URL(raw);
  // Drop common tracking params
  const drop = ["utm_source", "utm_medium", "utm_campaign", "utm_term", "utm_content", "fbclid", "gclid", "ref", "ref_src"];
  drop.forEach((k) => u.searchParams.delete(k));
  u.hash = "";
  return u.toString();
}

async function fetchHtml(url) {
  const ctl = new AbortController();
  const t = setTimeout(() => ctl.abort(), FETCH_TIMEOUT_MS);
  try {
    const res = await fetch(url, {
      signal: ctl.signal,
      redirect: "follow",
      headers: {
        "User-Agent":
          "Mozilla/5.0 (compatible; CondenseBot/1.0; +https://condense.app)",
        "Accept": "text/html,application/xhtml+xml",
      },
    });
    if (!res.ok) throw new HttpsError("unavailable", `Fetch failed: ${res.status}`);
    const reader = res.body.getReader();
    let received = 0;
    const chunks = [];
    while (true) {
      const { done, value } = await reader.read();
      if (done) break;
      received += value.length;
      if (received > MAX_HTML_BYTES) throw new HttpsError("resource-exhausted", "Page too large");
      chunks.push(value);
    }
    return Buffer.concat(chunks).toString("utf8");
  } finally {
    clearTimeout(t);
  }
}

function extract(html, url) {
  const dom = new JSDOM(html, { url });
  const reader = new Readability(dom.window.document);
  const article = reader.parse();
  if (!article || !article.textContent || article.textContent.trim().length < 200) {
    throw new HttpsError("failed-precondition", "Could not extract article text (paywall or non-article page?)");
  }
  // Trim absurdly long inputs to ~12k words
  const text = article.textContent.replace(/\s+/g, " ").trim().slice(0, 60_000);
  const favicon = `https://www.google.com/s2/favicons?domain=${new URL(url).hostname}&sz=64`;
  return { title: article.title || "Untitled", text, favicon };
}

async function summarize(apiKey, { title, text, url }) {
  const client = new OpenAI({ apiKey, baseURL: NIM_BASE_URL });
  const sys =
    "You condense articles. Return STRICT JSON with keys `tldr` and `brief`. " +
    "`tldr` = 3 to 4 sentences, plain English, captures the core claim, who/what/why, and the key takeaway. No fluff, no preamble. " +
    "`brief` = ~120 words covering main points, key numbers, named entities, and any 'why this matters'. " +
    "Never hallucinate. If the text is a paywall teaser, say so in the brief.";
  const user = `TITLE: ${title}\nURL: ${url}\n\nARTICLE:\n${text}`;
  const resp = await client.chat.completions.create({
    model: NIM_MODEL,
    temperature: 0.3,
    response_format: { type: "json_object" },
    messages: [
      { role: "system", content: sys },
      { role: "user", content: user },
    ],
  });
  const raw = resp.choices?.[0]?.message?.content || "{}";
  let parsed;
  try { parsed = JSON.parse(raw); } catch (e) {
    throw new HttpsError("internal", "Bad JSON from model");
  }
  if (!parsed.tldr || !parsed.brief) {
    throw new HttpsError("internal", "Model returned incomplete summary");
  }
  return { tldr: String(parsed.tldr).trim(), brief: String(parsed.brief).trim() };
}

async function checkAndIncrementQuota(uid) {
  const day = new Date().toISOString().slice(0, 10); // YYYY-MM-DD UTC
  const ref = db().doc(`users/${uid}/quota/${day}`);
  await db().runTransaction(async (tx) => {
    const snap = await tx.get(ref);
    const count = snap.exists ? (snap.data().count || 0) : 0;
    if (count >= DAILY_LIMIT) {
      throw new HttpsError("resource-exhausted", `Daily limit (${DAILY_LIMIT}) reached`);
    }
    tx.set(ref, { count: count + 1, updatedAt: admin.firestore.FieldValue.serverTimestamp() }, { merge: true });
  });
}

exports.condense = onCall(
  { secrets: [NIM_API_KEY], cors: true, timeoutSeconds: 60 },
  async (req) => {
    if (!req.auth) throw new HttpsError("unauthenticated", "Sign in required");
    const uid = req.auth.uid;
    const raw = (req.data?.url || "").trim();
    if (!raw) throw new HttpsError("invalid-argument", "url required");

    let url;
    try { url = normalizeUrl(raw); }
    catch { throw new HttpsError("invalid-argument", "Invalid URL"); }

    const urlHash = sha256(url);
    const cacheRef = db().doc(`summaries/${urlHash}`);
    const cached = await cacheRef.get();
    if (cached.exists) {
      const d = cached.data();
      return { urlHash, url, title: d.title, favicon: d.favicon, tldr: d.tldr, brief: d.brief, cached: true };
    }

    await checkAndIncrementQuota(uid);

    logger.info("Condensing", { url, uid });
    const html = await fetchHtml(url);
    const { title, text, favicon } = extract(html, url);
    const { tldr, brief } = await summarize(NIM_API_KEY.value(), { title, text, url });

    const doc = {
      url,
      urlHash,
      title,
      favicon,
      domain: new URL(url).hostname,
      tldr,
      brief,
      generatedAt: admin.firestore.FieldValue.serverTimestamp(),
      model: NIM_MODEL,
    };
    await cacheRef.set(doc);
    return { urlHash, url, title, favicon, tldr, brief, cached: false };
  }
);
