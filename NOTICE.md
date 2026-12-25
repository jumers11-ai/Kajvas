# Pochodzenie kodu i licencje

Ta aplikacja jest rozpowszechniana na licencji **GNU General Public License v3** (plik `LICENSE`).
Wybór tej licencji nie jest przypadkowy: część kodu pochodzi z projektu na GPL-3 i ta licencja
przechodzi na całość.

## Co skąd pochodzi

| Część | Źródło | Licencja |
| --- | --- | --- |
| Protokół KW1281, bloki identyfikacji i pamięci błędów, adaptacje, ścieżka wsadu EDC15 i EDC16, adaptacje EDC16 po KWP2000 | [kw1281test](https://github.com/gmenounos/kw1281test), Greg Menounos | MIT |
| Ścieżka wsadu Bosch ME7 po KWP2000 — sesje, przesyłanie, sekwencja zamykająca, układy sektorów pamięci | [NefMoto Open Source ME7 ECU Flasher](https://github.com/NefMoto/NefMotoOpenSource), Nefarious Motorsports Inc | GPL-3 |
| Edytor map, wykrywanie map i sum kontrolnych EDC15P, łatki, kalkulatory | VAGEDCSuitePlus (kod źródłowy dostarczony przez użytkownika) | — |
| Kroje pisma Barlow, Saira Semi Condensed i JetBrains Mono | Google Fonts / JetBrains | SIL Open Font License 1.1 |

Teksty licencji krojów pisma są w `app/src/main/assets/licenses/`.

## Wymagane noty

Części wywodzące się z **kw1281test** zachowują notę licencji MIT:

```
MIT License
Copyright © 2021 Greg Menounos

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Części wywodzące się z **NefMoto Open Source** zachowują notę:

```
Nefarious Motorsports ME7 ECU Flasher
Copyright (C) 2017  Nefarious Motorsports Inc

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.
```

## Zmiany wobec oryginałów

GPL-3 wymaga oznaczenia istotnych zmian. Kod nie jest kopią: został przepisany z C# na Kotlin, z
innym podziałem na klasy i innym interfejsem użytkownika (Android zamiast Windows). Zachowana jest
kolejność i treść ramek protokołu — to one muszą się zgadzać, bo rozmawiają ze sterownikiem w aucie.
Pliki wywodzące się z któregoś ze źródeł mają to napisane w komentarzu na początku.

## Testy wyjść (elementów wykonawczych)

Nazwy wyjść testowych (`OutputTestNames.kt`) i przebieg bloku 04 wywodzą się z projektu kw1281test (licencja MIT),
przetłumaczone na polski. Żadnego kodu ani danych z innych, nieopisanych tu bibliotek nie użyto.
