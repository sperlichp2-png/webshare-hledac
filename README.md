# Webshare hledač

Android aplikace pro hledání a přehrávání souborů z Webshare.cz. Je udělaná pro telefon a přehlednější než web.

## Co umí
- přihlášení k účtu Webshare (heslo se neukládá, jen šifrovaný token)
- hledání s historií
- kategorie: Video, Filmy, Seriály, Hudba, Obrázky, Archivy, Dokumenty, Vše
- filtry kvality (4K, 1080p, 720p, SD) a jazyka (CZ, CZ tit, SK, EN), řazení
- detail souboru: rozlišení, délka, zvukové stopy, hodnocení
- přehrávač ExoPlayer: preferuje českou zvukovou stopu, umí titulky a pokračuje tam, kde jsi skončil
- „Jiný přehrávač“ (např. VLC), stažení do složky Stažené, kopírování a poslání odkazu
- oblíbené soubory, stav VIP

## Instalace
APK se sestaví automaticky po každé změně (GitHub Actions).
Stáhni `WebshareHledac.apk` z poslední verze v sekci **Releases** a nainstaluj ji.
Novější verze jde nainstalovat přes starší, protože APK se pokaždé podepisuje stejným klíčem `app/stabilni.keystore`.
Klíč je veřejně v repozitáři, takže slouží jen pro tuhle osobní aplikaci.
