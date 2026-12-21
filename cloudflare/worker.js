// PvS Cinema – schvalování zařízení (Cloudflare Worker + KV úložiště "PVS" + tajná proměnná "KLIC")
const J = (o, s = 200) =>
  new Response(JSON.stringify(o), { status: s, headers: { "content-type": "application/json; charset=utf-8" } });
const CODE = /^[0-9A-F]{4}-[0-9A-F]{4}$/;
const MAX = 300;

async function readJson(req) {
  try { return await req.json(); } catch (e) { return {}; }
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const p = url.pathname;
    const admin = !!env.KLIC && req.headers.get("x-klic") === env.KLIC;
    try {
      // Zařízení: odeslání žádosti
      if (p === "/zadost" && req.method === "POST") {
        const b = await readJson(req);
        const code = String(b.code || "").toUpperCase();
        if (!CODE.test(code)) return J({ error: "kod" }, 400);
        const key = "d:" + code;
        const cur = await env.PVS.get(key, "json");
        if (cur) {
          // Už existuje: stav se nemění (zamítnuté zařízení se samo nepřepíše), jen aktualizuji jméno čekajícího.
          if (cur.status === "pending" && b.name) {
            cur.name = String(b.name).slice(0, 40);
            cur.device = String(b.device || "").slice(0, 60);
            await env.PVS.put(key, JSON.stringify(cur));
          }
          return J({ status: cur.status });
        }
        const all = await env.PVS.list({ prefix: "d:", limit: MAX });
        if (all.keys.length >= MAX) return J({ error: "plno" }, 429);
        const rec = {
          code, status: "pending", ts: Date.now(),
          name: String(b.name || "").slice(0, 40),
          device: String(b.device || "").slice(0, 60),
        };
        await env.PVS.put(key, JSON.stringify(rec));
        return J({ status: "pending" });
      }

      // Zařízení: dotaz na stav
      if (p === "/stav" && req.method === "GET") {
        const code = String(url.searchParams.get("code") || "").toUpperCase();
        if (!CODE.test(code)) return J({ error: "kod" }, 400);
        const cur = await env.PVS.get("d:" + code, "json");
        return J(cur ? { status: cur.status, name: cur.name } : { status: "none" });
      }

      // Správce: seznam
      if (p === "/seznam" && req.method === "GET") {
        if (!admin) return J({ error: "klic" }, 401);
        const all = await env.PVS.list({ prefix: "d:", limit: MAX });
        const items = [];
        for (const k of all.keys) {
          const v = await env.PVS.get(k.name, "json");
          if (v) items.push(v);
        }
        items.sort((a, b) => b.ts - a.ts);
        return J({ items });
      }

      // Správce: rozhodnutí (approved / denied / delete)
      if (p === "/rozhodnout" && req.method === "POST") {
        if (!admin) return J({ error: "klic" }, 401);
        const b = await readJson(req);
        const code = String(b.code || "").toUpperCase();
        if (!CODE.test(code)) return J({ error: "kod" }, 400);
        const key = "d:" + code;
        if (b.status === "delete") {
          await env.PVS.delete(key);
          return J({ ok: true });
        }
        if (b.status !== "approved" && b.status !== "denied") return J({ error: "stav" }, 400);
        const cur = (await env.PVS.get(key, "json")) || { code, ts: Date.now(), name: "", device: "" };
        cur.status = b.status;
        await env.PVS.put(key, JSON.stringify(cur));
        return J({ ok: true });
      }

      return J({ app: "PvS Cinema přístup" });
    } catch (e) {
      return J({ error: "chyba" }, 500);
    }
  },
};
