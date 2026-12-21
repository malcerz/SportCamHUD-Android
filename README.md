# SportCamHUD na Androida

**[Pobierz najnowszy podpisany APK](https://github.com/malcerz/SportCamHUD-Android/releases/download/latest/SportCamHUD-release.apk)** · [GitHub Releases](https://github.com/malcerz/SportCamHUD-Android/releases/tag/latest)

Port windowsowej aplikacji (PySide6) nakładającej telemetrię na nagrania z kamer sportowych.
Kotlin + Jetpack Compose, minSdk 26 (Android 8.0), eksport przez Media3 Transformer.

## Wycinanie i podgląd eksportu (1.6.6)

- Na osi czasu pod podglądem przesuń pozycję, naciśnij A, przesuń pozycję i naciśnij B. Znaczniki można przeciągać palcem lub myszą. Wytnij usuwa zaznaczony odcinek z wyniku; kreskowanie pokazuje już usunięte odcinki. Cofnij i Przywróć całość pozwalają odtworzyć materiał bez zmian w źródłach.
- Wiele cięć może obejmować granice MP4. Eksport łączy wszystkie pozostałe fragmenty w kolejności projektu, a FIT/GPMF pozostają w czasie oryginalnego nagrania. Długość wyniku jest obliczana z pozostałych fragmentów. Podgląd edycji pozostaje na osi czasu źródła, aby można było obejrzeć i przywrócić wycięcia.
- Podczas eksportu opcjonalny podgląd pokazuje wyjście GPU Media3 z HUD, bez drugiego dekodera. Wykorzystuje eksperymentalny DebugViewProvider (Media3 1.7.1); może zmniejszać FPS. Jeżeli eksport z podglądem zgłosi błąd, aplikacja ponawia ten sam profil bez podglądu. Benchmark zawsze działa bez tej funkcji.

## Grafiki Lean i czcionki HUD (1.6.4)

- Wbudowany rower `rower_ico.png` jest identyczny z plikiem z repozytorium Windows. Przed redystrybucją potwierdź prawa do tej grafiki. Dostępne są również belka, brak grafiki i własne PNG. Punkt obrotu X/Y jest zgodny z parametrami Windows.
- Ustawienia → Wygląd: wybór czcionki globalnej, import TTF/OTF pod nazwą rodziny Windows (np. Digital-7, Digital-7 Mono, IONA-U1) i import własnej ikony PNG pod nazwą pliku. Zasoby pozostają lokalne w aplikacji.
- Wallpoet i Orbitron są dostępne od razu; oba fonty z Google Fonts na licencji SIL OFL (teksty licencji w assets/fonts). Digital-7 i IONA-U1 nie znajdują się w repo Windows: nie są dołączane do APK; należy zaimportować własne legalnie posiadane pliki.
- Właściwości każdego wskaźnika pozwalają wybrać indywidualny font lub dziedziczenie globalnego. Klucze `global.font`, `indicators.*.font`, `graphic`, `graphic_path`, `pivot_x/y` zachowują semantykę Windows. Dla własnych grafik ścieżka Windows jest rozpoznawana według nazwy pliku, po lokalnym imporcie. Same zasoby nie są osadzane w JSON.
- Podgląd i eksport używają tej samej implementacji. Na Androidzie 10+ brakujące glify korzystają z systemowego fallbacku; Arial jest zastępowany systemowym sans-serif.

## Regulowany interfejs desktopowy (1.6.3)

- W Ustawienia → Wygląd można wybrać Automatyczny, Mobilny lub Desktop / Ready For. W trybie desktopowym pasek zakładek pozostaje widoczny, także w mniejszym oknie.
- Przeciągnij pionowy separator myszą w lewo/prawo, aby zmienić szerokość panelu. Kursor zmienia się na poziomą strzałkę, a proporcja paneli jest zapamiętywana. Domyślna szerokość panelu to około 32% dostępnego okna; można przywrócić ją w Ustawieniach.
- Naprawiono również błąd kompilacji 1.6.2 związany z dostępem do wymiarów okna w zagnieżdżonych zakresach Compose.

## Ready For / Smart Connect i okna desktopowe (1.6.2)

- Rozmieszczenie paneli zależy od faktycznej szerokości i wysokości okna, nie od orientacji telefonu.
- Szerokie okno: podgląd po lewej, przewijany panel Projekt / Wskaźniki / Eksport / Ustawienia po prawej. Na ekranie zewnętrznym i w trybie wielookienkowym nawigacja pozostaje widoczna.
- Wąskie okno: przy braku MP4 wszystkie kontrolki są dostępne bez pustego podglądu; po wczytaniu filmu jego podgląd zajmuje najwyżej 40% dostępnej wysokości.
- Na telefonie w typowym trybie poziomym pozostaje wysuwany dolny pasek.

## Jak zbudować

1. Otwórz katalog `android-app` w Android Studio (Narwhal lub nowszym) i poczekaj na synchronizację Gradle.
2. Uruchom konfigurację `app` na telefonie albo zbuduj APK: `./gradlew :app:assembleDebug`
   (wynik: `app/build/outputs/apk/debug/app-debug.apk`).
3. Testy logiki (bez Androida): `./gradlew :core:test`. Test `RenderPreviewTest` zapisuje podgląd HUD
   do `core/build/hud-preview/`.

Wymagane: JDK 17+, Android SDK 36.

## Co działa (przeniesione z wersji Windows)

- **Wskaźniki**: zegary (gauge), kompas (igła / róża), paski (linijka pozioma, pionowa dla nachylenia,
  segmenty baterii), wartości tekstowe, data/godzina z ikoną zegara, wykresy (cała aktywność / film / okno),
  mapa trasy (kafelki CARTO/Esri, opcja „track up” i okrągła maska). Domyślny układ to port `default_layout`;
  pozycje w % kadru, skalowanie jak w oryginale (`s()`, `min_dim`, obrys tekstu).
- **Edytor wskaźników**: włączanie/wyłączanie, przeciąganie po podglądzie, edycja parametrów,
  wiele układów, import/eksport JSON (zgodny formatem z wersją Windows).
- **Pliki FIT**: oficjalne Garmin FIT SDK. Prędkość, dystans, wysokość, tętno, kadencja, moc, temperatura,
  bateria Garmina, kurs i nachylenie wyliczane z GPS, czas aktywny (pauzy), dodatkowe pola rekordu jako
  `fit_<nazwa>` i pola deweloperskie jako `fit_dev_<nazwa>`.
- **Synchronizacja czasu**: SmartSync jak w oryginale (bezpośrednio → korekta strefy czasowej →
  wyrównanie startu) plus ręczna korekta ± sekundy.
- **Garmin Connect**: logowanie przez stronę Garmin SSO w WebView (hasło nigdy nie trafia do aplikacji),
  wymiana biletu na tokeny DI OAuth2, odświeżanie tokenów, tokeny szyfrowane w magazynie kluczy Androida.
  Automatyczne dopasowanie aktywności do filmu (ten sam algorytm punktacji co w Windows), wybór z listy
  przy niejednoznaczności, pamięć podręczna pobranych FIT.
- **Telemetria GoPro (GPMF)**: czytana prosto ze ścieżki `gpmd` w pliku MP4 (bez FFmpeg). GPS (GPS9 i starszy
  GPS5+GPSU), ISO, czas naświetlania, temperatura kamery oraz przechył liczony z akcelerometru i żyroskopu
  (filtr komplementarny jak w TeleM, z osią, kalibracją, odwróceniem, mnożnikiem i wygładzaniem). Czas startu filmu
  bierze się z GPS kamery, a SmartSync najpierw dopasowuje ślad GPS z FIT do śladu GPS kamery. Bez pliku FIT
  prędkość, dystans, wysokość, kurs i mapa idą z GPS GoPro.
- **Eksport**: film z nałożonym HUD do `Filmy/SportCamHUD`, wybór fragmentu, postęp,
  chwilowe i średnie FPS (klatki przekazane do nakładki Media3), licznik klatek HUD, czas od startu
  i szacowany czas do końca (na podstawie postępu Media3). Przy finalizacji ETA jest orientacyjne.
  Udostępnianie działa z systemowej galerii.
  Aplikację można też otworzyć przez „Udostępnij” z galerii.

## Projekty wieloplikowe (Android 1.5.0)

- W **Projekt → Wybierz filmy MP4** zaznacz kolejne rozdziały nagrania; opcja **Dodaj MP4** dołącza pliki do projektu.
- Kolejność jest ustalana według daty utworzenia pliku MP4, a następnie nazwy. Podgląd odtwarza wszystkie źródła kolejno, ze wspólnym suwakiem czasu.
- Projekt używa wspólnego FIT i układu HUD; każdy plik zachowuje własne GPMF i zakres przycięcia. W eksporcie zakres dotyczy aktywnego klipu; wszystkie niepuste fragmenty są łączone.
- **Połącz i renderuj jeden film z HUD** tworzy jeden wynikowy MP4 za pomocą jednej sekwencji Media3, we wspólnej rozdzielczości pierwszego uwzględnionego klipu. Zachowuje dźwięk; fragmenty bez audio otrzymują ciszę. Nie tworzy osobnych wynikowych MP4 dla poszczególnych rozdziałów.
- Wykresy i trasa są ograniczone do zakresu aktualnego klipu, a wartości narastające FIT zachowują czas i dystans aktywności. Benchmark nadal mierzy aktywny klip.
- Edytor wskaźników obsługuje pinch-to-zoom 1–4×, przesuwanie widoku i przeciąganie wskaźników w powiększeniu; zapisane pozycje HUD nie zależą od zoomu.

## Aktualizacje przez GitHub (Android 1.4.0+)

- Od wersji **1.4.0** aplikacja samodzielnie sprawdza aktualizacje w publicznym repo
  `malcerz/SportCamHUD-Android` przy uruchomieniu, najwyżej raz na 12 godzin.
  W **Ustawienia → Aktualizacje z GitHub** można wyłączyć sprawdzanie automatyczne
  lub uruchomić **Sprawdź aktualizacje** ręcznie.
- Gdy pojawi się nowszy `versionCode`, program pokaże wersję i zapyta o zgodę.
  Po kliknięciu **Pobierz aktualizację** pobierze `SportCamHUD-release.apk` z
  GitHub Releases. Sprawdza SHA-256, rozmiar, identyfikator paczki,
  `versionCode` i **zgodność podpisu deweloperskiego** z zainstalowaną aplikacją.
  Dopiero po tych kontrolach przycisk **Zainstaluj** otwiera instalator Androida.
- **Nie ma cichej instalacji**: użytkownik musi zatwierdzić ją w Androidzie.
  Przy pierwszej aktualizacji Android może poprosić o włączenie opcji
  „Zezwalaj z tego źródła” dla SportCamHUD. Po jej przyznaniu wróć do
  aplikacji i ponownie kliknij **Zainstaluj**.
- GitHub Actions generuje `SportCamHUD-update.json` bezpośrednio na podstawie
  *podpisanego APK*, publikuje go razem z APK w wydaniu `latest` i uzupełnia
  nazwę wydania numerem wersji. Ręczne utrzymywanie pliku manifestu nie jest wymagane.
- **Ważne dla kolejnych wersji:** aby program zaoferował aktualizację, trzeba
  podnieść `versionCode` w `app/build.gradle.kts` (oraz odpowiednio
  `versionName`). Przebudowa z niezmienionym `versionCode` nie będzie
  wykrywana jako nowa wersja.
- Wersję **1.4.0 trzeba jeszcze pobrać i zainstalować ręcznie**, ponieważ starsze
  wersje aplikacji nie miały wbudowanego updatera. Wszystkie następne aktualizacje
  będą wykrywane w samej aplikacji.

## Kodeki i benchmark eksportu (Android 1.3.0)

- Eksport MP4 obsługuje wybór **H.264/AVC**, **H.265/HEVC** i **AV1**.
  H.264 pozostaje domyślny dla zgodności. H.265 i AV1 są aktywne tylko po
  wykryciu enkodera *sprzętowego* o wejściu Surface, zgodnego z wybraną
  rozdzielczością. Sam dekoder AV1 nie jest wystarczający.
  Wybór zapisuje się w ustawieniach aplikacji. Błąd kodowania nie powoduje
  cichej zamiany kodeka na H.264.
- W zakładce **Eksport** wybierz rozdzielczość i kodek, następnie przycisk
  **Benchmark: 3 × 12 s**. Dla tego samego fragmentu wykonywane są kolejno:
  (1) **kodek bez HUD**: Presentation + enkoder, bez BitmapOverlay,
  (2) **pusta nakładka GL**: ten sam enkoder, czyszczona bitmapa i transfer do GL,
  (3) **pełny HUD**: rzeczywisty render wskaźników.
- Wyniki prezentują FPS, czas kodowania, liczbę klatek, użyty enkoder lub
  czytelny błąd. Media3 `ExportResult` służy do sprawdzenia, czy naprawdę
  nastąpiło **transkodowanie** (szybki transmux oznacza test niemiarodajny).
  Pomiar FPS bazuje na zakodowanych klatkach i czasie transkodowania, a nie
  samym liczniku bitmap HUD.
- Benchmark pomija audio, nie zapisuje filmów w galerii i usuwa trzy MP4
  tymczasowe. Nie wykonuje automatycznych zmian rozdzielczości między etapami.
  Przed rozpoczęciem zatrzymuje dekoder podglądu, a po zakończeniu go przywraca.
- Wskazania maksymalnych FPS z `MediaCodecInfo` są *szacunkami sterownika*.
  Sprzętowa dostępność kodera nie gwarantuje sukcesu dla każdego GoPro HDR
  ani wydajności powyżej czasu rzeczywistego.

## Korekta położenia HUD (Android 1.2.1)

- `track_map` z Windows `def_layout.json` wykorzystuje `map_anchor: "topleft"`:
  współrzędne `x` i `y` oznaczają lewy górny róg mapy. Poprzedni Android
  błędnie traktował je jako środek, przez co mapa była obcinana przez krawędź filmu.
  Starsze układy bez tej flagi przeliczane są kompatybilnie z Windows.
- W zakładce **Wskaźniki** dotknij element na podglądzie lub wybierz go z listy.
  Zaznaczenie pokazuje obrys i uchwyt; przeciągnij palcem na filmie, by zmienić
  pozycję. Puszczenie palca zapisuje współrzędne w JSON. Przycisk **Właściwości**
  otwiera dodatkowe opcje i pola X/Y w procentach. Wybranie pozycji z listy nie
  blokuje już podglądu oknem dialogowym.
- **Pełny ekran edycji**: na ekranie Wskaźniki kliknij `⛶ Pełny ekran edycji`
  lub `⛶ Edytuj` na podglądzie. W poziomie podgląd dopasowuje się do wysokości,
  więc wskaźniki można chwytać bez zasłaniających paneli. `Zakończ edycję`
  lub systemowy Wstecz wraca do listy i właściwości.
- Tekst pionowych linijek przy krawędziach jest kierowany do wnętrza kadru.
  Zaawansowane style Windows nie są jeszcze w pełni identyczne na Androidzie.

## Wspólny preset z Windows i GPMF

- Android zawiera `app/src/main/assets/def_layout.json`, skopiowany z gałęzi `main`
  `malcerz/SportCamHUD`. Na świeżej instalacji lub po `Resetuj układ` używa właśnie tego presetu.
- Import i eksport JSON nie domiesza automatycznie wskaźników Androida: nazwy kluczy,
  pola `source`, style, układ, `global`, `integrations`, `smoothing` i nieznane opcje
  zachowują się podczas cyklu import → eksport. Jest to **zgodność pliku i odwzorowania danych**;
  nie wszystkie zaawansowane efekty graficzne Windows mają jeszcze identyczny renderer Android.
- Odczyt GPMF odbywa się ze ścieżki `gpmd` pliku GoPro przez deskryptor z losowym dostępem.
  W Projekt/Eksport aplikacja informuje o GPS, ISO, migawce, temperaturze i IMU albo zgłasza
  brak metadanych/błąd odczytu. Przy obecności FIT brakujące strumienie GPS są uzupełniane z GPMF.
  Odczyt jest zależny od dostępności ścieżki `gpmd` i możliwości seek dostawcy pliku.

## Czego nie przeniesiono

- Telemetrii DJI i łączenia wielu plików z jednej jazdy (multifile).
- Plików GPX.
- Sprzętowych potoków FFmpeg (zastąpione przez Media3, który i tak używa sprzętowego kodeka telefonu).

## Do sprawdzenia na urządzeniu

Moduł `core` jest przetestowany (21 testów, w tym dekodowanie FIT, GPMF na syntetycznym nagraniu GoPro, synchronizacja, dopasowanie aktywności,
klient Garmin na atrapie serwera i render HUD). Modułu `app` nie dało się skompilować w środowisku, w którym
powstał (brak dostępu do repozytorium Google Maven), dlatego przy pierwszym uruchomieniu warto sprawdzić:
- orientację nakładki dla filmów nagranych pionowo / z rotacją w metadanych,
- czy przy eksporcie przyciętego fragmentu wskaźniki zgadzają się z obrazem,
- logowanie do Garmin Connect (Garmin zmienia od czasu do czasu identyfikatory klienta; lista zapasowych
  jest w `GarminAuthClient`).

## Struktura

```
core/   czysty Kotlin/JVM: telemetry/, fit/, garmin/, layout/, render/ (rysowanie przez interfejs HudCanvas)
app/    Android: UI w Compose (ui/), eksport Media3 (export/), logowanie Garmin (garmin/),
        HudCanvas na android.graphics (render/), HudViewModel
```
