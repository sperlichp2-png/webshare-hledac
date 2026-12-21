# PvS Cinema

Android aplikace pro hledání a přehrávání souborů z Webshare.cz. Je udělaná pro telefon a přehlednější než web.

## Co umí
- přihlášení k účtu Webshare (heslo se neukládá, jen šifrovaný token)
- hledání s historií
- kategorie: Video, Filmy, Seriály, Hudba, Obrázky, Archivy, Dokumenty, Erotika (lze skrýt v Účtu), Vše
- filtry kvality (4K, 1080p, 720p, SD) a jazyka (CZ, CZ tit, SK, EN), řazení
- detail souboru: rozlišení, délka, zvukové stopy, hodnocení
- přehrávač přes celý displej (i výřez kamery), přepínač Vyplnit / Celé video, otáčení (na šířku / na výšku / automaticky)
- posuvníky jasu (vlevo) a hlasitosti (vpravo): tlačítkem, tažením prstu nebo tlačítky hlasitosti
- výběr zvukové stopy (preferuje češtinu), zesílení tichého zvuku, zvýraznění dialogů (zesílení středového kanálu při smíchání 5.1/7.1 do stereo, jako v Kodi), upozornění na nepodporovaný zvuk (DTS)
- titulky: výběr, vypnutí, velikost, hledání českých titulků přímo na Webshare (i ve Windows-1250)
- obraz v obraze, ovládání z oznámení / sluchátek, pokračování tam, kde jsi skončil
- Material You barvy, světlý/tmavý motiv, adaptivní a tematická ikona, rozvržení na šířku a pro tablet
- sdílení názvu z jiné aplikace (např. ČSFD) rovnou do hledání, zkratky na ikoně (Hledat, Oblíbené)
- „Jiný přehrávač“ (např. VLC), stažení do složky Stažené, kopírování a poslání odkazu
- nabídka verzí jako v Kodi: výsledky seskupené podle titulu, verze podle jazyka (CZ dabing, CZ titulky, SK, EN) a kvality, se zvukovými stopami a rozlišením
- přehrávač s FFmpeg: zvuk AC3, E-AC3, DTS, TrueHD hraje vždy; větší vyrovnávací paměť a automatický nový pokus při výpadku
- **televize**: nainstaluj stejné APK i do Android TV a jednou ho tam otevři – telefon pak posílá videa do TV appky (plný zvuk, MKV), ovládání z telefonu; záložně i Chromecast
- žebříčky z TMDB (trendy, populární, nejlépe hodnocené, novinky, tipy, pro děti, žánry, vánoční, české pohádky) – klepnutím hledat na Webshare; API klíč se vkládá v appce, není v kódu
- hlasové ovládání česky: 🎤 hledání, „pusť Pelíšky na televizi“ (najde a pustí nejlepší CZ verzi), „pauza“, „přetoč o 5 minut“, „hlasitěji“…
- v televizi celá appka ovladatelná dálkovým ovladačem; z telefonu jde poslat text do TV a synchronizovat nastavení (přihlášení, klíč TMDB, vzhled)
- hlavní stránka: Pokračovat v přehrávání (rozkoukané s postupem), dlaždice Historie / Žebříčky / Oblíbené; hledání pro dospělé se do historie neukládá
- oblíbené ve vlastních složkách; žebříčky jen s filmy, které jsou opravdu na Webshare (bez trailerů)
- záložka Soubory: vlastní soubory a složky na Webshare, přehrávání, nová složka, mazání, nahrávání z telefonu
- žebříčky: řazení podle hodnocení/data/názvu, filtr ★ 6+/7+/8+
- tlačítko Stop na ovladači film úplně vypne a vrátí do menu
- oblíbené soubory, stav VIP

## Aktualizace
Od verze 1.12.0 se appka aktualizuje sama: při spuštění zkontroluje GitHub a nabídne tlačítko **Aktualizovat**. Televizi aktualizuješ z telefonu (Účet → Aktualizace → Aktualizovat i televizi) a na TV jen potvrdíš Instalovat.

## Instalace
APK se sestaví automaticky po každé změně (GitHub Actions).
Stáhni `PvSCinema-X.Y.Z.apk` z poslední verze v sekci **Releases** (číslo v názvu = verze appky, najdeš ji i v Účtu a na obrazovce v TV) a nainstaluj ji.
Novější verze jde nainstalovat přes starší, protože APK se pokaždé podepisuje stejným klíčem `app/stabilni.keystore`.
Klíč je veřejně v repozitáři, takže slouží jen pro tuhle osobní aplikaci.

## Přístup jen pro povolená zařízení
Seznam je v souboru `pristup.json`:
```json
{
  "enabled": true,
  "devices": [
    { "code": "7F3A-91C2", "name": "Pavel – telefon" }
  ]
}
```
- `enabled: false` = kontrola vypnutá, appka funguje všude.
- `owners` = otisky (SHA-256 z `pvs-owner:<uživatel webshare malými písmeny>`) účtů správce – zařízení přihlášená tímto účtem kontrolou neprochází.
- Nové zařízení: appka ukáže formulář (přezdívka + kód zařízení) a žádost se pošle zprávou. Řádek s kódem přidej do `devices`.
- Zablokování: smaž řádek (nebo přidej `"blocked": true`). Projeví se při dalším spuštění appky.
- Bez internetu appka pustí zařízení ověřené v posledních 7 dnech.
- Soubor je veřejný – piš přezdívky, ne celá jména.
