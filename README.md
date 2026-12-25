# VAG Anything Tool

Edytor map, rejestrator danych na żywo i programator sterowników **Bosch EDC15** na Androida — port aplikacji
VAGEDCSuite+ z Windowsa, zbudowany wokół rdzenia w czystym Kotlinie przetłumaczonego z oryginalnych źródeł C#.

**APK budujesz sam** (patrz *Budowanie*). Nic tutaj nie było kompilowane z prawdziwymi bibliotekami Androida,
bo port powstał w środowisku bez dostępu do repozytorium Google; tę część robi za Ciebie GitHub Actions przy
pierwszym wypchnięciu.

---

## ⚠ Przeczytaj, zanim cokolwiek podłączysz

* **Zapis do sterownika może go zniszczyć.** Przerwany zapis zostawia EDC15 bez działającego programu. Telefon
  jest gorszym gospodarzem dla takiej operacji niż laptop: może paść bateria, wtyk USB-OTG potrafi się obluzować,
  a Android bywa skłonny ubić aplikację w tle. Aplikacja trzyma usługę pierwszoplanową, blokadę uśpienia i nie
  pozwala wygasić ekranu w trakcie zapisu, ale to nie uratuje Cię przed wypadniętą wtyczką.
* Trzymaj **prostownik na aucie** i nie dopuść do utraty zasilania silnika, zapłonu ani telefonu podczas zapisu.
* **Zawsze najpierw odczytaj i zapisz oryginalny wsad**, i zachowaj ten plik.
* **Po każdej edycji popraw sumy kontrolne** (ekran Wsad → *Popraw*). EDC15 przy złej sumie zachowuje się
  nieprzewidywalnie.
* Tryb awaryjny istnieje dla miękko zablokowanego sterownika, ale nieudany zapis może też wymagać narzędzi
  warsztatowych (tryb boot), których ta aplikacja świadomie nie obsługuje.

Kod programatora to wierny, bajt po bajcie, port obsługi EDC15 z projektu
[kw1281test](https://github.com/gmenounos/kw1281test), ale **żadna część tego portu nie była sprawdzona na
prawdziwym sterowniku** — tylko na symulowanych sterownikach w testach rdzenia. Pierwszy odczyt potraktuj jak
eksperyment, na sterowniku, który możesz stracić, i nie zapisuj, dopóki odczyt nie zacznie działać powtarzalnie.

---

## Co potrafi

### Opisy kodów usterek

Są dwa źródła i aplikacja ich nie miesza, bo na podstawie opisu usterki kupuje się części:

* **Kody znormalizowane OBD-II** (P0…, część P2… i P3…) — znaczenie definiuje norma SAE J2012 / ISO 15031-6, jednakowe u każdego producenta. Opisy są wpisane w aplikację.
* **Pięciocyfrowe kody VAG-a** (00561) i **kody producenta** (P1…) — normy nie ma, a ich bazą jest oprogramowanie diagnostyczne, którego aplikacja nie powiela. Tu opisów nie zgaduje: pokazuje sam kod i pozwala **wczytać własną listę** (jedna linia na kod, kod i opis rozdzielone średnikiem, przecinkiem, tabulatorem, znakiem równości albo spacją).

Gdy opisu nie ma, aplikacja pisze dlaczego, zamiast zostawiać puste miejsce.

### Strojenie na żywo — gdzie jesteśmy

Strojenie na żywo (zmiana komórki mapy przy pracującym silniku, w RAM-ie, z powrotem do kalibracji z flasha po
rozłączeniu) wymaga **trzech** rzeczy naraz:

1. **Drogi zapisu do pamięci** — jest. KW1281 ma obok odczytu (blok 01) także zapis: **blok 0C**, adres
   16-bitowy i do 255 bajtów. W EDC15P ta przestrzeń obejmuje RAM (C000–FDFF). Czy sterownik pozwoli pisać pod
   danym adresem, odpowiada on sam — odmową albo jej brakiem. Narzędzia → **„Próba zapisu do pamięci”** o to pyta:
   odczyt przed zapisem, zapis, odczyt kontrolny, przywrócenie poprzedniej wartości. Tryb domyślny zapisuje
   **tę samą wartość**, która tam jest, więc nie zmienia niczego nawet na chwilę; tryb z odwróconym bitem
   rozstrzyga dodatkowo, czy zapis faktycznie dochodzi. Przy pracującym silniku próba jest odmawiana — i jest to
   odczyt obrotów z bloku 001, a nie ostrzeżenie do zignorowania.
2. **Miejsca w RAM-ie na mapę** — EDC15P ma około 16 KB RAM-u i prawie cały jest zajęty. Mapa 16×16 słów to
   512 bajtów plus osie, więc realnie mieści się jedna, może dwie małe mapy — nie cała kalibracja.
3. **Łatki w oprogramowaniu sterownika** — **tego jeszcze nie ma**. EDC15 czyta mapy z flasha, więc bez łatki,
   która przekieruje odczyt konkretnej mapy na bufor w RAM-ie, sam zapis do RAM-u mapy nie zmieni. Łatka musi też
   bezpiecznie wracać do flasha, gdy bufor nie jest zainicjowany — inaczej po restarcie silnik czytałby śmieci.
   Jest przypisana do wersji oprogramowania i wymaga sprawdzenia na stanowisku, nie w aucie.

### Tempo odczytu na żywo

Zmierzone, nie oszacowane: jeden odczyt grupy to 60 bajtów w obie strony (z echem kabla), czyli przy 9600 bodach
**63 ms** — samo łącze pozwala na około 16 odczytów na sekundę. O tym, czy widać to w praktyce, decydują trzy rzeczy:

1. **Licznik opóźnienia przejściówki USB.** Każda operacja odczytu płaci go osobno. Aplikacja ustawia go na 1 ms na
   układach FTDI; pozostałe (CH340, CP210x, PL2303) takiego ustawienia nie mają. Przy domyślnych 16 ms ta sama
   grupa idzie 378 zamiast 63 ms. Stan licznika widać na ekranie „Na żywo” podczas odczytu.
2. **Liczba czytanych grup.** Idą po kolei, więc każda wartość odświeża się tempem podzielonym przez liczbę grup.
   Jedna grupa to najpłynniejszy obraz; ekran pokazuje wyliczone odświeżenie na wartość.
3. **Grupa szybka (96)** — w sterowniku z łatką szybkiej diagnostyki jeden blok niesie kilkanaście wielkości naraz,
   więc koszt wymiany płaci się raz zamiast raz na grupę. To jest właściwa odpowiedź na „niech zmienia się płynnie”
   przy EDC15.

Sam protokół KW1281 potwierdza każdy bajt jego dopełnieniem, więc liczby bajtów nie da się zmniejszyć — da się za to
zmniejszyć liczbę sięgnięć po nie. Echo kabla i dopełnienie odbierane są jedną operacją zamiast dwóch, co zbiło
liczbę operacji odczytu na grupę z 40 do 21.

### Rodziny sterowników

W karcie sterownika wybiera się rodzinę, bo od niej zależy sposób wybudzenia i protokół. Wybór jest świadomy, a nie automatyczny: pomyłka kończy się ciszą na magistrali, a zgadywanie zostawiłoby komunikat „brak odpowiedzi" bez wskazówki, co zmienić.

| Rodzina | Jak się łączy | Czego dotyczy |
| --- | --- | --- |
| **EDC15 i pozostałe sterowniki** | wybudzenie 5-bodowe, KW1281 | EDC15, skrzynia, ABS, komfort… — **a także benzynowe ME7 pod adresem 01**, bo ono również odpowiada KW1281. Diagnostykę ME7 (bloki pomiarowe, pamięć błędów, adaptacje) robi się właśnie tu. |
| **EDC16 i nowsze** | wybudzenie szybkie (ISO 14230), KWP2000 | EDC16 po zimnym starcie bywa głuchy na wybudzenie 5-bodowe, a EDC15 z kolei nie znosi szybkiego. |
| **ME7 w trybie KWP2000** | pod adresem **11** część wsadów odpowiada KWP2000 od razu; pod **01** trzeba przejść przez KW1281, zakończyć sesję i wybudzić powtórnie — co działa **wyłącznie przy zatrzymanym silniku** | tryb do pracy na wsadzie ME7. Są wsady mające tylko jedno z tych wejść, więc gdy jedno milczy, drugie bywa właściwe. |

Odczyt bloków, pamięć błędów i adaptacje działają w każdej z nich — adaptacje blokami KW1281 albo procedurami KWP2000, zależnie od tego, czym sterownik odpowiedział.

### Interfejsy

Aplikacja obsługuje dwa światy sprzętu i warto wiedzieć, czym się różnią, bo to różnica w budowie, a nie w oprogramowaniu:

| Interfejs | Podłączenie | Co potrafi |
| --- | --- | --- |
| **Kabel KKL** (FTDI, CH340, CP210x, PL2303) | USB-OTG | **Wszystko**: bloki pomiarowe VAG-a, pamięć błędów sterowników, adaptacje, tryb podstawowy, odczyt i zapis wsadu. Kabel nie ma własnego procesora protokołu — cały protokół prowadzi aplikacja, więc możliwy jest KW1281 z potwierdzaniem bajt po bajcie. |
| **ELM327** | USB, Bluetooth, Bluetooth LE, Wi-Fi | **Tylko generyczne OBD-II.** ELM327 jest interpreterem: sam rozmawia z autem i nie udostępnia pojedynczych bajtów K-line, więc KW1281 jest przez niego niewykonalny — i żadne oprogramowanie tego nie obejdzie. |

Interfejsów Ross-Tech (HEX-V2, HEX-NET) użyć się nie da: producent podaje, że nie potrafią pracować jako zwykła przelotka szeregowa i nie współpracują z oprogramowaniem innym niż VCDS.

Wybór jest dwustopniowy: najpierw rodzaj (kabel KKL albo ELM327), a przy ELM327 — sposób podłączenia (kabel USB, Bluetooth, Bluetooth LE, Wi-Fi), który o możliwościach nie decyduje w niczym. Dostęp do Bluetootha aplikacja przyznaje przyciskiem w tej samej karcie; od Androida 12 jest to uprawnienie przyznawane w czasie działania, a prosi wyłącznie o łączenie z adapterem już sparowanym w systemie — nie o skanowanie otoczenia, więc nie wymaga dostępu do lokalizacji.

Wybrany interfejs jest wspólny dla całej aplikacji, a ekrany wymagające kabla KKL mówią wprost, czego brakuje, zamiast milczeć albo próbować i zawieść w połowie. Zapis wsadu jest przez interpreter zablokowany twardo.

| Ekran | Co dostajesz |
|---|---|
| **Wsad** | Otwarcie wsadu EDC15P 512 KB (`.bin`), numery Bosch / części / oprogramowania, liczba znalezionych map i bloków kodu, sprawdzanie i poprawianie sum kontrolnych, nałożenie i zdjęcie **łatki szybkiej diagnostyki** oraz **poprawki gorącego startu**, zapis do nowego pliku, cofanie i ponawianie. |
| **Mapy** | Wszystkie wykryte mapy pogrupowane po kategoriach, z wyszukiwarką, filtrem bloków kodu, ukrywaniem map i skrótami „Tuning" znanymi ze wstążki wersji na Windows (dawka kierowcy, SVRL, mapy doładowania PID, BIP, przełączniki). |
| **Edytor mapy** | Przycisk **„Śledź teraz"** łączy się ze sterownikiem jednym dotknięciem i pokazuje bieżące wartości silnika na otwartej mapie — sam dobiera bloki pomiarowe, które niosą kanały pasujące do osi tej mapy (a gdy żaden nie pasuje, mówi to wprost zamiast czytać losową grupę). Poza tym: tabela z oryginalnym kolorowaniem, nagłówki osi w prawdziwych jednostkach, zaznaczanie długim przytrzymaniem i przeciągnięciem, `+/−`, `× %`, ustawienie wartości, wygładzanie (liniowe i proporcjonalne), zero/maks., widok szesnastkowy / dziesiętny / przeliczony, cofanie per mapa oraz **ślad na mapie** w dwóch odmianach: *na żywo* — pierścień na komórce, w której silnik jest w tej chwili, i cieniowany ogon — oraz *z logu*, gdzie nagrany przejazd rysuje się na mapie, a każda odwiedzona komórka jest podbarwiona, z kursorem czasu przesuwanym w przeglądarce logów. |
| **Na żywo** | Połączenie z **wybranym sterownikiem** przez kabel KKL, z jego identyfikacją — silnik, skrzynia, ABS, zestaw wskaźników, moduł komfortu i dalsze z listy, a adres spoza listy można wpisać ręcznie. Wybór sterownika jest wspólny z pamięcią błędów. Nazwy kanałów są tylko dla silnika — dołączony plik etykiet opisuje wyłącznie jego, a w innym sterowniku ta sama grupa niesie co innego; wartości i jednostki są prawidłowe wszędzie, bo ich skalowanie przychodzi ze sterownika. Bloki pomiarowe wybierasz z listy, która dla silnika zna nazwy kanałów każdej grupy (dowolną grupę można też dopisać numerem), a czytane są po kolei — zwykłe grupy KW1281 i **szybka grupa 96** w sterowniku z łatką. Parametry zaznaczasz pojedynczo na liście z bieżącą wartością i min/maks., zaznaczone trafiają na wykres, a przebieg nagrywasz do **CSV w formacie VCDS** zapisywanego jako plik, ze znacznikami. |
| **Pamięć błędów** | Odczyt i kasowanie zapisanych kodów błędów **tego samego wybranego sterownika**, po KW1281 i po KWP2000 (EDC16), w notacji VCDS: numer kodu, typ błędu i oznaczenie błędu sporadycznego. Po skasowaniu aplikacja od razu pokazuje, co wróciło — czyli które usterki występują teraz, a nie są pamiątką po czymś, co minęło. Opisów słownych nie ma celowo: ich źródłem są pliki etykiet VCDS, których ta aplikacja nie zawiera. Sterowniki mówiące KWP2000 obsługiwane są usługami 18 i 14; tam bajt statusu pokazywany jest surowo, bo jego bity znaczą co innego niż w KW1281. |
| **Adaptacje** | Kanały adaptacyjne wybranego sterownika, w obu protokołach: w **KW1281** blokami 21/22/2A, w **KWP2000 (EDC16 i nowsze)** rodziną procedur 31 B8/B9/BA/BB z dostępem zabezpieczającym (usługa 27) zamiast logowania — to inny mechanizm i inny kod, co interfejs mówi wprost. Przy zapisie na EDC16 kod warsztatu odczytywany jest wprost ze sterownika i odsyłany bez zmian, więc zapis nie nadpisuje cudzego wpisu. Dalej: odczyt kanału, **próba wartości bez zapisu** (blok 22 — sterownik pracuje z nią tylko do końca sesji) i zapis na stałe (blok 2A), z logowaniem (blok 2B) dla kanałów, które go wymagają. Zapis wymaga wcześniejszego odczytu kanału, idzie przez potwierdzenie pokazujące starą i nową wartość, a po nim następuje odczyt kontrolny. Każda zmiana trafia do **trwałego dziennika** razem ze starą wartością — to jest to, czym da się ją cofnąć. Gdy sesja przerwie się między wysłaniem zapisu a potwierdzeniem, aplikacja mówi wprost, że wynik jest nieznany, zamiast zgadywać. Znaczeń kanałów i ich zakresów aplikacja nie podaje: są w plikach etykiet VCDS, których nie zawiera. |
| **Tryb podstawowy** | Przełącznik na ekranie „Na żywo": grupy czytane są blokiem 28 zamiast 29, czyli sterownik **wykonuje** procedurę przypisaną do grupy (pomiar ilości wtrysku, ruch zaworu EGR, sterowanie doładowaniem). Włączenie przez potwierdzenie, w trakcie widoczny czerwony baner, tryb kończy się wraz z zatrzymaniem odczytu. |
| **OBD-II** | Generyczne OBD-II przez interfejs typu **ELM327** — po USB, Bluetoothie, Bluetoothie LE albo Wi-Fi. Dane na żywo z parametrów zgłoszonych przez sterownik (wzory z normy SAE J1979), kody usterek zapisane, oczekujące i trwałe, kasowanie kodów i odczyt VIN. Działa na każdym aucie z gniazdem OBD-II, niezależnie od marki. Osobny ekran, bo to inny system numeracji kodów niż pięciocyfrowe kody VAG-a. |
| **Sterownik** | Karta „Co działa dla której rodziny” mówi wprost, czego się spodziewać: EDC15 — odczyt i zapis, ME7 — odczyt wsadu, EDC16 — nic. **Rozpoznanie sterownika dzieje się samo**, a odczyt wsadu idzie ścieżką właściwą dla tego, co odpowiedziało: EDC15 programem ładującym w RAM-ie, **ME7 przez KWP2000** (sesja rozwojowa, dostęp zabezpieczający, upload, a na koniec sekwencja gasząca bit, który w ME7 ustawia samo zalogowanie — bez niej sterownik zapisałby kod P0602). Rozmiar pamięci ME7 rozpoznaje się pytaniem do sterownika. Rodzinę można też **wymusić ręcznie** — potrzebne dlatego, że część wsadów ME7 w ogóle nie podaje nazwy rodziny w identyfikacji i automat wypada wtedy jako niepewny. **Zapisu ME7 nie ma** i aplikacja mówi to wprost: przerwany zapis ME7 zostawia stan, z którego nie umie wyjść.: przed odczytem i przed zapisem aplikacja pyta sterownik, czym jest (sam odczyt identyfikacji), i zatrzymuje się, gdy odpowie, że nie jest EDC15 — zamiast wysyłać mu klucze logowania, których nie zna. Wariant EDC15 dobiera się sam. Odczyt całych 512 KB i zapis wsadu z powrotem przez KWP2000 z loaderem w RAM-ie, z wyborem wariantu i prędkości, zapisem sektorowym lub pełnym, weryfikacją i trybem awaryjnym. |
| **Narzędzia** | Podgląd i edytor szesnastkowy, przeglądarka logów VCDS (wykres, statystyki kanałów, kursor czasu i sterowanie śladem na mapie), kalkulator EOI, ekstrapolacja czasów wtrysku, dekoder VIN, edytor ukrytych map. |

## Tryb symulacji

Przełącznik **Tryb symulacji** jest na górze karty „Interfejs” (ekran Na żywo). Po włączeniu aplikacja łączy się
z udawanym sterownikiem zamiast z kablem, więc nie trzeba auta ani przejściówki, a na każdym ekranie świeci pasek
„TRYB SYMULACJI”. Przy ELM327 (dowolny sposób połączenia) odpowiada symulowany adapter z kilkoma parametrami
i dwoma kodami P.

Sterownik odpowiada na **dowolny adres** z listy modułów (silnik, ABS, klimatyzacja, poduszki, zegary, bramka CAN
i reszta katalogu), w obu protokołach — KW1281 i KWP2000 (rodzina EDC16). Działają: identyfikacja, dane na żywo
(wartości się zmieniają), odczyt i kasowanie błędów, adaptacje i tryb podstawowy, próba zapisu do pamięci.
Stan modułu przeżywa zamknięcie połączenia — skasowany błąd nie wraca po ponownym połączeniu, a zapisana adaptacja
jest widoczna przy następnym odczycie — do chwili użycia „Przywróć stan modułów”. Usterka oznaczona w profilu
jako trwała wraca po skasowaniu, tak jak na prawdziwym aucie. Przełącznik „Silnik pracuje” pozwala sprawdzić
obie gałęzie próby zapisu do pamięci.

**Czego to nie jest.** Numery części, kody błędów i kanały adaptacji są wymyślone, a wartości pomiarowe to poprawnie
zakodowane, ale dowolne liczby. Symulacja pokazuje, że działa obsługa po stronie aplikacji — nie, że zadziała na
konkretnym sterowniku. Nie obejmuje odczytu i zapisu wsadu, a **kodowania aplikacja jeszcze nie ma**.
Włączenie symulacji nie jest zapamiętywane między uruchomieniami, żeby nikt nie podłączył się do prawdziwego auta,
widząc dane wymyślone przez program.

## Edytor map EDC16 (U1, U31, U34)

Pliki EDC16 otwierają się w tym samym edytorze co EDC15, ale z dwiema istotnymi różnicami.

**Kolejność bajtów.** EDC15 stoi na C167 (little-endian), a EDC16 na MPC5xx PowerPC (**big-endian**). Ta sama
tablica odczytana z odwrotną kolejnością bajtów daje wartości bez sensu, a zapisana odwrotnie psuje plik.
Dlatego kolejność bajtów jest cechą mapy, a nie założeniem edytora: formaty to `u8`, `s8`, `u16be`, `s16be`,
`u16le`, `s16le`. Dla EDC16 domyślny jest `u16be`.

**Adresy map nie pochodzą z aplikacji.** W EDC16 adresy map zależą od wersji oprogramowania sterownika, a nie
od jego modelu — dwa egzemplarze EDC16U34 z różnymi numerami oprogramowania mają mapy gdzie indziej. Wbudowanej
listy adresów tu nie ma i nie będzie, dopóki nie będzie skąd jej wziąć; zmyślony adres psuje plik po cichu.
Adresy biorą się więc z dwóch źródeł:

1. **Plik definicji** — tekst, jedna mapa w linii, pola po średniku:

   ```
   # nazwa; adres hex; kolumny; wiersze; format; mnożnik; offset; jednostka; oś X hex; oś Y hex
   Dawka wtrysku; 1A2B40; 16; 16; u16be; 0.01; 0; mg/wtrysk; 1A2B00; 1A2B20
   Ogranicznik dymienia; 1A3000; 16; 1; u8
   ```

   Wymagane są cztery pierwsze pola. Błędna linia nie przerywa wczytywania — dostaje swój numer i powód.

2. **Wyszukiwarka kształtów** — gdy definicji nie ma. Mapy leżą obok swoich osi, a oś to ciąg wartości
   rosnących gładko; wyszukiwarka znajduje takie ciągi i sprawdza, co leży zaraz za nimi. Dwie osie i blok o
   długości ich iloczynu to kształt tablicy. **Nie** daje nazw, jednostek ani przeliczników — tych w pliku nie
   ma, siedzą w pliku DAMOS/A2L — i daje fałszywe trafienia, bo każdy rosnący ciąg bajtów wygląda jak oś. To są
   propozycje do obejrzenia w edytorze, a nie rozpoznane mapy.

### Warianty i rozmiar pliku

| Wariant | Procesor | Flash | EEPROM |
| --- | --- | --- | --- |
| EDC16U1 | MPC555 / MPC556 | 1 MB | 95320 |
| EDC16U31 | MPC563 / MPC564 | 2 MB | 95320 |
| EDC16U34 | MPC561 / MPC562 | 2 MB | 95320 |

Rozmiar jest sprawdzany przy otwarciu, bo pomylenie wariantu kończy się zabitym sterownikiem (wgranie pliku
1 MB do sterownika z 2 MB flasha). U31 i U34 mają ten sam rozmiar, więc samego pliku nie da się między nimi
rozstrzygnąć — aplikacja mówi wtedy wprost, że pasują oba, zamiast zgadywać. Napis `EDC16U…` znaleziony w pliku
rozstrzyga; sprzeczność napisu z rozmiarem jest zgłaszana, a nie uśredniana.

### Czego dla EDC16 nie ma

- **Korekcji sum kontrolnych.** Zrobiona jest wyłącznie dla EDC15P. Puszczona na plik EDC16 wpisałaby wyliczone
  wartości pod adresy EDC15, czyli po cichu uszkodziła plik w miejscach bez związku z sumami — dlatego przyciski
  od sum są dla tych plików **wyłączone**, a nie udające, że coś poprawiają. Plik po edycji zapisz i popraw sumy
  narzędziem, które EDC16 obsługuje, zanim go wgrasz.
- **Wgrywania i zgrywania EDC16 przez tę aplikację.** Ścieżka zapisu do sterownika przyjmuje wyłącznie pliki
  512 kB (EDC15), więc plik EDC16 nie zostanie tam wysłany.
- **Nazw map.** Bez pliku DAMOS/A2L nie ma skąd ich wziąć.

## Testy wyjść, warianty map, łatka pliku, presety

- **Testy wyjść** (ekran Na żywo → „Testy wyjść"): przechodzenie po elementach wykonawczych sterownika
  (KW1281 blok 04, EDC16 przez KWP). Nazwy wyjść pochodzą z kw1281test (MIT, tłumaczone). Tylko przy wyłączonym
  silniku; w EDC16 każde wyjście trzeba świadomie włączyć osobnym przyciskiem.
- **Warianty zestawu map** (lista map): zapamiętanie stanu wszystkich map pod nazwą, przełączanie (jeden krok
  cofania), porównanie z bieżącym plikiem; zapis na dysku przy pliku. To warianty PLIKU, nie przełącznik w
  sterowniku.
- **Łatka pliku** (lista map): opis „adres; bajty oryginału; bajty po zmianie" dostarcza użytkownik. Aplikacja
  nie wozi własnych bajtów: odmawia, gdy plik nie ma dokładnie bajtów oryginału, zastosowanie to jeden krok
  cofania, sumy EDC15 są poprawiane, raport ma SHA-256 przed i po. Łatkę, która zmienia kod sterownika (np.
  przełączanie zestawów sprzęgłem i tempomatem), trzeba sprawdzić na ławie — aplikacja tego nie zastąpi.
- **Presety adaptacji** (ekran adaptacji): nazwane zestawy „kanał + wartość" z pliku użytkownika wypełniają pola;
  zapis idzie zwykłym testem i potwierdzeniem. Aplikacja nie zgaduje numerów kanałów.

## Sprzęt

Kabel **KKL** („głupi", bez interpretera) na układzie FTDI FT232R, CH340, CP210x lub PL2303 i **przejściówka
USB-OTG**. Aplikacja poprosi o uprawnienie USB przy pierwszym podłączeniu. Przejściówki ELM327 (Bluetooth, Wi-Fi)
**nie są obsługiwane**: protokoły EDC15 wymagają bezpośredniego sterowania linią (budzenie 5-bodowe, impulsy
break, dokładne czasy), czego firmware ELM327 nie udostępnia.

## Budowanie

### GitHub Actions (nie potrzebujesz żadnych narzędzi)

1. Załóż repozytorium i wypchnij do niego zawartość tego folderu (gałąź `main` albo `master`).
2. Przepływ z `.github/workflows/android.yml` uruchamia się przy każdym wypchnięciu. Wejdź w zakładkę **Actions**,
   poczekaj, aż *Android APK* się zakończy, i pobierz artefakt **VAG-Anything-Tool-debug-apk**.
3. Rozpakuj zip i zainstaluj `.apk` na telefonie (zezwól menedżerowi plików na instalację z nieznanych źródeł).
4. Wypchnięcie tagu zaczynającego się od `v` (np. `git tag v0.1.0 && git push --tags`) dodatkowo dołącza APK do
   wydania na GitHubie — z takiego linku instaluje się wprost na telefonie.

APK jest podpisany standardowym kluczem debugowym — wystarczy na własny telefon, nie nadaje się do dystrybucji.

### Lokalnie (Android Studio)

Otwórz folder, poczekaj na synchronizację Gradle, potem *Build → Build APK(s)* albo `./gradlew :app:assembleDebug`.
Wymaga JDK 17 i Android SDK (compileSdk 35). Minimalna wersja Androida: 8.0 (API 26).

## Układ projektu

```
core/     czysty Kotlin/JVM, bez zależności od Androida — przetłumaczona logika
  parser/     wykrywanie map EDC15P (port EDC15PFileParser.cs, ~6,7 tys. linii C#)
  checksum/   sprawdzanie i poprawianie sum kontrolnych EDC15P
  patch/      łatka szybkiej diagnostyki, poprawka gorącego startu, rodziny programów, ukryte mapy
  map/        warstwa danych map: tabele, operacje edycji, ślad, skróty tuningowe
  kline/      K-line na żywo: sesje KW1281 / KWP2000, szybkie grupy, katalog bloków, zapis CSV
  flash/      KWP2000 + loader w RAM: odczyt i zapis pamięci, EEPROM, sumy sektorów
  calc/       kalkulator EOI, ekstrapolacja czasów wtrysku
  logs/       parsowanie logów CSV z VCDS i podawanie ich jako źródła śladu
  session/    otwarty wsad z cofaniem zmian
app/      aplikacja na Androida (Jetpack Compose) i transport USB-serial
tools/    run-selftests.sh — uruchamia testy rdzenia samodzielnym kotlinc-em
```

### Testy rdzenia

Rdzeń ma własne testy (symulowane sterowniki dla protokołów K-line i loadera, syntetyczne wsady dla parsera, sum
kontrolnych i łatek, log VCDS dla śladu na mapie). To zwykłe programy z `main()`, więc nie potrzebują żadnego
frameworka:

```bash
KOTLINC=/ścieżka/do/kotlinc tools/run-selftests.sh
```

Wszystkie przechodzą. Czego nie są w stanie udowodnić — zachowania wobec prawdziwego sprzętu; patrz ostrzeżenie
wyżej.

## Jak to było sprawdzane

* **Rdzeń** pokrywają jego własne testy (wyżej).
* **Warstwy aplikacji** nie dało się tutaj skompilować z prawdziwym Compose (zablokowane repozytorium), więc była
  sprawdzana typowo wobec ręcznie napisanych namiastek API, a potem trzykrotnie przejrzana — pod kątem zgodności
  API Compose/Androida, bezpieczeństwa ścieżki zapisu i jeszcze raz po poprawkach. Wykryto i naprawiono m.in.:
  `remember` wewnątrz `LazyColumn` (blokowało build), usługę pierwszoplanową mogącą ubić proces w trakcie zapisu
  na Androidzie 14+, zmianę motywu odczepiającą przycisk Stop od trwającego zapisu, wyciek połączenia USB
  blokujący ponowną próbę ratującą sterownik oraz pętlę odczytu gubiącą bajty przy wysokich prędkościach.
* Czego to nie dowodzi: **zachowania na prawdziwym sprzęcie**. Pierwszy odczyt na realnym sterowniku wciąż będzie
  pierwszym prawdziwym testem tego kodu.

## Czego świadomie nie ma

Nieprzeniesione: obsługa EDC16/EDC17, MSA i Marelli, warianty EEPROM w trybie boot (tylko na stole), eksport XDF,
eksport do Excela i raportów oraz edytor kafelków pulpitu z wersji na Windows. Wykrywanie map i sumy kontrolne
obejmują wyłącznie EDC15P — tak jak ścieżka oryginału istotna na Androidzie.

## Licencja

Aplikacja jest na licencji **GNU GPL v3** (plik `LICENSE`). Pochodzenie poszczególnych części i wymagane noty: `NOTICE.md`.

## Licencje krojów pisma

Kroje pisma dołączone do aplikacji: **Barlow**, **Saira Semi Condensed** i **JetBrains Mono**, wszystkie na licencji SIL Open Font
License 1.1 — teksty licencji w `app/src/main/assets/licenses/`.
