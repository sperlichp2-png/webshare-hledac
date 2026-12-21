# Schvalování zařízení přes Cloudflare (zdarma)

1. Na cloudflare.com si založ účet (bez karty).
2. Workers & Pages → Create → Worker → pojmenuj `pvs-pristup` → Deploy.
3. Edit code → smaž všechno, vlož obsah souboru `worker.js` → Deploy.
4. Storage & Databases → KV → Create namespace → název `pvs-pristup`.
5. U workeru: Settings → Bindings → Add → KV namespace → proměnná `PVS`, vyber `pvs-pristup` → Deploy.
6. Settings → Variables and Secrets → Add → typ Secret, název `KLIC`, hodnota = tvoje dlouhé heslo správce (vymysli si, nikomu ho neposílej) → Deploy.
7. Adresu workeru (`https://pvs-pristup.NĚCO.workers.dev`) pošli Claudovi – není tajná. Doplní se do `pristup.json` (pole `server`).
8. V appce: Účet → Přístup → Žádosti o přístup → zadej klíč `KLIC`. Nové žádosti pak schvaluješ tlačítkem.
