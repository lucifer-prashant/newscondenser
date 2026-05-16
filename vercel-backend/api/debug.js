/**
 * POST /api/debug   { "url": "..." }
 * No auth. Returns the raw fetch result + what each extraction stage produced.
 * Useful for: "why did the model hallucinate for THIS URL?"
 *
 * Safe to leave running for personal use. Add a token check later if you publish.
 */

const { JSDOM } = require("jsdom");
const { Readability } = require("@mozilla/readability");
const OpenAI = require("openai");

const FETCH_TIMEOUT_MS = 15_000;
const NIM_BASE_URL = "https://integrate.api.nvidia.com/v1";
const NIM_MODEL = "openai/gpt-oss-20b";
const GROQ_BASE_URL = "https://api.groq.com/openai/v1";
const GROQ_MODEL = "llama-3.3-70b-versatile";

const USER_AGENTS = [
  "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36",
  "Mozilla/5.0 (iPhone; CPU iPhone OS 17_4 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/17.4 Mobile/15E148 Safari/604.1",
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
        "Upgrade-Insecure-Requests": "1",
      },
    });
    const buf = Buffer.from(await res.arrayBuffer());
    return { ua, status: res.status, size: buf.length, contentType: res.headers.get("content-type") || "", html: buf.toString("utf8") };
  } finally {
    clearTimeout(t);
  }
}

function extractTitleFromHtml(html) {
  const m = html.match(/<title[^>]*>([\s\S]*?)<\/title>/i);
  return m ? m[1].replace(/\s+/g, " ").trim() : "";
}

function tryReadability(html, url) {
  try {
    const dom = new JSDOM(html, { url });
    const a = new Readability(dom.window.document).parse();
    if (!a) return null;
    const full = (a.textContent || "").replace(/\s+/g, " ").trim();
    return { title: a.title || "", length: full.length, excerpt: full.slice(0, 1500), _full: full };
  } catch (e) {
    return { error: e.message };
  }
}

function linkDensity(el) {
  const total = (el.textContent || "").length;
  if (total < 30) return 0;
  let linked = 0;
  el.querySelectorAll("a").forEach(a => { linked += (a.textContent || "").length; });
  return linked / total;
}

function tryRawStrip(html, url) {
  try {
    const dom = new JSDOM(html, { url });
    const doc = dom.window.document;
    doc.querySelectorAll("script, style, noscript, nav, header, footer, aside, form, iframe, svg, button").forEach(n => n.remove());
    const candidates = Array.from(doc.querySelectorAll("article, main, [role=main], #content, .content, .post, .entry-content"));
    let target = candidates.sort((a, b) => (b.textContent?.length || 0) - (a.textContent?.length || 0))[0] || doc.body;
    target.querySelectorAll("div, section, ul, ol").forEach(el => {
      const ld = linkDensity(el);
      const len = (el.textContent || "").length;
      if (len > 80 && ld > 0.4) el.remove();
    });
    const text = (target?.textContent || "").replace(/\s+/g, " ").trim();
    return { length: text.length, excerpt: text.slice(0, 1500), _full: text };
  } catch (e) {
    return { error: e.message };
  }
}

function scrubBoilerplate(input) {
  let t = input;
  t = t.replace(/\b\d+\s*Questions?\s*[·•]?\s*Test Your Knowledge[\s\S]*?(?:Challenge Complete[^.]*?Try Again|See My Score[^.]*?Try Again)/gi, " ");
  t = t.replace(/(?:\b\d+\s*\/\s*\d+\b[\s\S]{10,1200}?\bCorrect!\s[\s\S]{10,800}?(?:Continue|See My Score)){2,}/gi, " ");
  t = t.replace(/Newsletter:[\s\S]{0,80}?\b(?:Subscribing to the newsletter|Get Updates)[\s\S]{0,500}?(?:unsubscribe anytime|Privacy Policy)\.?/gi, " ");
  t = t.replace(/Subscribing to the newsletter[\s\S]{0,600}?(?:unsubscribe anytime|Privacy Policy)\.?/gi, " ");
  t = t.replace(/\bSign in to your [\w\s]{1,30} account\b/gi, " ");
  t = t.replace(/\bRelated\s+[^.]{15,250}?\bPosts?\s+\d+\s+By\s+[A-Z][a-z]+\s+[A-Z][a-z]+\b/g, " ");
  t = t.replace(/^By\s+[A-Z][a-z]+(?:\s+[A-Z][a-z]+){1,3}\s+Published\s+[A-Z][a-z]+\s+\d{1,2},\s*\d{4}[\s\S]{0,600}?(?=[A-Z][a-z]+\s+is\s+|\.\s+[A-Z][a-z]+\s+[A-Z]|For\s+a\s+|The\s+|If\s+|When\s+|It\s+|Most\s+)/, " ");
  t = t.replace(/When\s+(?:he|she|they)['']s\s+not\s+\w+[^.]{10,300}\./gi, " ");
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

function pickBest(readability, rawStrip) {
  const candidates = [];
  if (readability?._full) {
    const q = quizMarkerScore(readability._full);
    candidates.push({ kind: "readability", text: readability._full, title: readability.title, quiz: q, score: readability._full.length * (q >= 2 ? 0.15 : 1.0) });
  }
  if (rawStrip?._full) {
    const q = quizMarkerScore(rawStrip._full);
    candidates.push({ kind: "raw-html", text: rawStrip._full, title: "", quiz: q, score: rawStrip._full.length * (q >= 2 ? 0.15 : 1.0) });
  }
  candidates.sort((a, b) => b.score - a.score);
  return { best: candidates[0], all: candidates.map(c => ({ kind: c.kind, length: c.text.length, quiz: c.quiz, score: Math.round(c.score) })) };
}

module.exports = async (req, res) => {
  res.setHeader("Access-Control-Allow-Origin", "*");
  res.setHeader("Access-Control-Allow-Methods", "POST, OPTIONS");
  res.setHeader("Access-Control-Allow-Headers", "Content-Type");
  if (req.method === "OPTIONS") return res.status(204).end();
  if (req.method !== "POST") return res.status(405).json({ error: "POST only" });

  const url = (req.body?.url || "").trim();
  if (!url) return res.status(400).json({ error: "url required" });

  const attempts = [];
  let bestHtml = "";
  for (const ua of USER_AGENTS) {
    try {
      const r = await fetchOnce(url, ua);
      attempts.push({
        ua: ua.slice(0, 40),
        status: r.status,
        size: r.size,
        contentType: r.contentType,
        first500: r.html.slice(0, 500),
      });
      if (r.html.length > bestHtml.length) bestHtml = r.html;
    } catch (e) {
      attempts.push({ ua: ua.slice(0, 40), error: e.message });
    }
  }

  const titleTag = bestHtml ? extractTitleFromHtml(bestHtml) : "";
  const readability = bestHtml ? tryReadability(bestHtml, url) : null;
  const rawStrip = bestHtml ? tryRawStrip(bestHtml, url) : null;

  const picked = pickBest(readability, rawStrip);
  const winner = picked.best;

  const SYSTEM_PROMPT = [
    "You output STRICT JSON with keys `nuke`, `tldr`, `brief`. Nothing else.",
    "",
    "READ THE ARTICLE. Identify the author's thesis.",
    "",
    "MANDATORY ENTITY PRESERVATION: every named product, person, place, number, model, tool, framework, company, or specific noun in the article MUST appear in the brief, and the most important 1-2 in the nuke/tldr. Generic summaries are failures.",
    "",
    "- `nuke`: 1 sentence, ≤20 words. The single sharpest thesis statement, naming the key entities (e.g. 'Author swapped Claude for Qwen 2.5 on a Ugreen NAS for privacy.'). Never write a vague headline like 'AI agents will transform X' — name what specifically.",
    "- `tldr`: 1-2 sentences, ≤40 words. Thesis + the supporting reasons or specifics, with at least 2 named entities/numbers.",
    "- `brief`: ~120 words. Thesis first, then ALL the specifics the author cited (products, models, numbers, names), then why it matters.",
    "",
    "Hard rules:",
    "- Never start with 'The article', 'This piece', 'The post'.",
    "- If you find yourself writing a generic noun phrase, replace it with the specific entity from the article.",
    "- Never hallucinate. Pull only from the provided text.",
    "",
    "BAD: 'Qwen 2.5 is a suitable local LLM for smart homes.' (no Claude, no NAS, no specifics)",
    "GOOD: 'Author argues local Qwen 2.5 on a Ugreen NAS beats cloud Claude for smart-home automation due to privacy and cost.'"
  ].join("\n");

  const scrubbed = winner ? scrubBoilerplate(winner.text) : "";
  const articleText = scrubbed.slice(0, 60_000);
  const userMessage = winner ? `TITLE: ${titleTag || winner.title}\nURL: ${url}\nARTICLE:\n${articleText}` : "";

  let summary = null;
  let nimMs = null;
  let payload = null;

  if (req.body?.returnPayload) {
    payload = {
      model: NIM_MODEL,
      temperature: 0.2,
      response_format: { type: "json_object" },
      messages: [
        { role: "system", content: SYSTEM_PROMPT, lengthChars: SYSTEM_PROMPT.length },
        { role: "user", content: userMessage, lengthChars: userMessage.length, articleChars: articleText.length },
      ],
      _note: "Exact payload (other than no API call made) that goes to NIM via the OpenAI SDK.",
    };
  }

  if (req.body?.summarize && winner && winner.text.length > 200) {
    const provider = (req.body?.provider || "nim").toLowerCase();
    const cfg = provider === "groq"
      ? { apiKey: process.env.GROQ_API_KEY, baseURL: GROQ_BASE_URL, model: GROQ_MODEL }
      : { apiKey: process.env.NIM_API_KEY, baseURL: NIM_BASE_URL, model: NIM_MODEL };
    if (!cfg.apiKey) {
      summary = { error: `No API key set for provider=${provider}` };
    } else {
      try {
        const client = new OpenAI({ apiKey: cfg.apiKey, baseURL: cfg.baseURL });
        const start = Date.now();
        const resp = await client.chat.completions.create({
          model: cfg.model,
          temperature: 0.2,
          response_format: { type: "json_object" },
          messages: [
            { role: "system", content: SYSTEM_PROMPT },
            { role: "user", content: userMessage },
          ],
        });
        nimMs = Date.now() - start;
        summary = JSON.parse(resp.choices[0]?.message?.content || "{}");
        summary._provider = provider;
        summary._model = cfg.model;
      } catch (e) {
        summary = { error: e.message, provider, model: cfg.model };
      }
    }
  }

  // Trim internal fields before responding
  if (readability) delete readability._full;
  if (rawStrip) delete rawStrip._full;

  return res.status(200).json({
    url,
    fetchAttempts: attempts,
    titleTag,
    readability,
    rawStrip,
    candidates: picked.all,
    pickedVia: winner?.kind,
    scrubStats: winner ? { beforeLen: winner.text.length, afterLen: scrubbed.length, saved: winner.text.length - scrubbed.length } : null,
    payload,
    summary,
    nimMs,
  });
};
