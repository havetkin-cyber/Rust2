# Alexia AI – príkazy a návod

Všetko sa píše **priamo do chatu**. Veľké / malé písmená ani diakritika nevadia (`/zapis` = `/zápis`).
✅ = mobil (Android) · 🖥 = PC (Windows, Linux / SteamOS)

[⬇ Stiahnuť appku](README.md#stiahnuť) · [Všetky vydania](https://github.com/havetkin-cyber/alexia-ai-releas/releases)

---

## 📅 Kalendár ✅🖥

Fungujú aj bez načítaného modelu – Alexia odpovie hneď.

| Príkaz | Čo spraví |
|---|---|
| `/zapis 18.12.2026 doktor o 8:00` | zapíše udalosť s dátumom a časom |
| `/zapis v piatok o 18 doktor NZ` | deň v týždni (najbližší piatok) |
| `/zapis 18 doktor NZ` | dnes o 18:00 (ak už bolo, tak zajtra) |
| `/zapis zajtra porada` | bez času = **celodenná** udalosť |
| `/zmena doktor na 19.12. o 9:00` | presunie na iný deň a čas |
| `/zmena doktor o 10:30` | zmení len čas, dátum ostane |
| `/zmena doktor na zubár` | premenuje udalosť |
| `/zrus doktor` | zruší udalosť (aj z kalendára) |
| `/kalendar` | plán na najbližších 14 dní |

**Dátum:** `18.12.2026`, `18.12.`, `2026-12-18`, `dnes`, `zajtra`, `pozajtra`, `v pondelok`, `vo štvrtok`, `budúci piatok`
**Čas:** `8:00`, `o 8`, `14.30`, `18 h`, `o 18 hod`
**Iné názvy príkazov:** `/zápis`, `/zapísať`, `/note`, `/add` · `/zmeň`, `/zmeniť`, `/change`, `/edit` · `/zruš`, `/zrušiť`, `/vymaž`, `/cancel`, `/delete` · `/plán`, `/calendar`, `/agenda`

- ✅ **Mobil:** zápis ide priamo do systémového kalendára (Google Kalendár, Samsung…), ten pripomenie **hodinu vopred**.
  Pri prvom zápise appka požiada o povolenie ku kalendáru – kým ho nedáš, pripomenie Alexia.
- 🖥 **PC:** zápis sa otvorí v kalendári počítača (Outlook, Kalendár Windows, Thunderbird…) – len potvrdíš uloženie.
  Všetky zápisy sú aj v `Dokumenty/Alexia AI/Kalendar/Alexia.ics`. Hodinu vopred pripomenie Alexia (keď je appka zapnutá).
- `/zmena` a `/zrus` pracujú so zápismi, ktoré vytvorila Alexia.

## ⏰ Pripomienky ✅🖥

| Napíš | Príklad |
|---|---|
| za chvíľu | `pripomeň mi o 20 minút čaj`, `pripomeň mi za 2 hodiny pračku` |
| v čase | `pripomeň mi o 18:30 volať mame` |
| s dňom | `pripomeň mi zajtra o 8:00 lieky`, `pripomeň mi v piatok o 18 tréning` |
| s dátumom | `pripomeň mi 24.12. darčeky` (bez času = 9:00) |

Pripomienka príde ako upozornenie – v mobile aj pri zavretej appke a po reštarte, na PC ju Alexia aj povie nahlas.

## 🧠 Pamäť Alexie ✅🖥

| Napíš | Čo spraví |
|---|---|
| `zapamätaj si, že mám rád kávu bez cukru` | uloží si to natrvalo (vo všetkých chatoch) |
| `zabudni na kávu` | zabudne, čo sa týka kávy |
| `zabudni všetko` | vymaže celú pamäť |
| `čo o mne vieš?` | vypíše, čo si pamätá |

Sama si všimne aj `volám sa …`, `bývam v …` (použije pri počasí), `mám … rokov`.
Zoznam a mazanie: *Nastavenia → Pamäť Alexie*. Uložené šifrovane, len v tvojom zariadení.

## 🧰 Nástroje v chate ✅🖥

| Čo | Príklad |
|---|---|
| čas a dátum | `koľko je hodín?`, `aký je dnes deň?` |
| kalkulačka | `koľko je 1234 × 5,6`, `20 % z 150`, `odmocnina z 81` |
| počasie | `počasie v Košiciach`, `bude zajtra pršať?` (teraz + 4 dni) |
| hľadanie | `vyhľadaj na internete Štefánik` (Wikipédia) |

Na internet ide len počasie a hľadanie, a len keď sa naň výslovne spýtaš. Vypnúť: *Nastavenia → Nástroje v chate*.

## 🎨 Obrázky v chate

| Príkaz | Čo spraví | Kde |
|---|---|---|
| `/obrazok mačka na streche` | nakreslí obrázok (aj `nakresli …`, `namaľuj …`, `/img …`, `draw …`) | ✅🖥 |
| `/úprava seed 8234 pridaj čiapku` | upraví obrázok z appky podľa seedu (aj `uprav 8234 …`, `zmeň seed 8234 …`, `/edit 8234 add a hat`) | 🖥, ✅ cez PC |
| `/spoj seed 8234 a seed 5120: stoja spolu na ulici` | dve postavy z dvoch obrázkov na jednom | 🖥, ✅ cez PC |

Ťuknutím na štítok **Seed** pod obrázkom sa skopíruje `/úprava seed 12345 ` – stačí dopísať, čo zmeniť.
Upravovať sa dajú len obrázky vytvorené v Alexia AI.

## 🎬 Videá v chate 🖥

| Príkaz | Čo spraví |
|---|---|
| `/video pes beží po pláži` | video z textu (aj `sprav video: …`, `make a video …`) |
| `/aivideo …` | AI video (aj `sprav AI video …`) |
| `rozhýbaj 8234 vlasy vejú vo vetre` | rozhýbe obrázok z galérie podľa seedu (aj `animuj …`) |

V mobile: záložka **Videá PC** (úlohu spraví pripojené PC).

---

## 🎮 Ovládanie na PC / Legion Go S

| Kláves / tlačidlo | Čo spraví |
|---|---|
| **L1 / R1**, **L2 / R2** | prepínanie záložiek |
| páčka | posúvanie |
| **B** / **Esc** | späť |
| **Ctrl+Tab**, **F1–F5** | prepínanie záložiek |
| **PageUp / PageDown** | posúvanie po stránkach |

## 🔗 Mobil + PC

1. Na PC: *Nastavenia → Zdieľať môj model v sieti* – ukáže adresu a **PIN** (8 číslic).
2. V mobile: *Prepojenie zariadení → Nájsť v sieti* (rovnaká Wi-Fi) alebo zadaj adresu + PIN.
3. Mimo domu: [Tailscale](https://tailscale.com) na oboch zariadeniach a adresa `100.x.x.x`.

## 🔄 Aktualizácie

Appka sa aktualizuje **sama** (*Nastavenia → Aktualizácie*): PC si stiahne nový balík a vymení súbory, mobil stiahne a nainštaluje APK.
Netreba nič sťahovať nanovo – modely, chaty aj nastavenia ostanú.

## ❓ Keď niečo nejde

- **PC:** *Nastavenia → Aktualizácie → Otvoriť logy* (`alexia.log`, `sd.log`).
- Súbory na PC: `Dokumenty/Alexia AI` (Rozhovory, Obrazky, Videa, Hlasy, Logy, LoRA, Kalendar).
- Modely a nastavenia: `%LOCALAPPDATA%\AlexiaAI` (Windows), `~/.local/share/AlexiaAI` (Linux).
