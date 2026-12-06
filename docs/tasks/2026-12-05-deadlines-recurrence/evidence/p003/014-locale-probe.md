# 014 Locale probe on API 32 and API 36

Run by the coordinator at 2026-12-06 (machine clock about 07:10 EET). The probe source is [014-P003Probe.java](014-P003Probe.java), compiled with `javac --release 8` against android.jar and dexed with build-tools 37.0.0 `d8 --min-api 26`. It was run with `adb shell CLASSPATH=/data/local/tmp/p003probe.dex app_process /system/bin P003Probe`. The dex was removed from both devices afterwards, and removal was verified.

Each line reports:

- `WeekFields.of(l).firstDayOfWeek`;
- `Chronology.ofLocale(l)`;
- the SHORT date pattern from `DateTimeFormatterBuilder.getLocalizedDateTimePattern`, which is the source of Material's input format;
- 11 Dec 2026 formatted with that pattern;
- the Monday/Sunday standalone names;
- the header pattern from `DateFormat.getBestDateTimePattern(l, "yMMMM")` and its result;
- the `yMMMd` result;
- the zero digit.

## emulator-5556 (API 32, Android 12L)
```
en-US | first=SUNDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon | first=SUNDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-rg-gbzzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-GB | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
en-GB-u-fw-mon | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
en-GB-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
de-DE-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd.MM.yy | dec11=11.12.26 | names=Montag/M,Sonntag | header=MMMM y -> Dezember 2026 | yMMMd=11. Dez. 2026 | zero=0
ja-JP | first=SUNDAY | chrono=ISO | short=y/MM/dd | dec11=2026/12/11 | names=月曜日/月,日曜日 | header=y年M月 -> 2026年12月 | yMMMd=2026年12月11日 | zero=0
ja-JP-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=y/MM/dd | dec11=2026/12/11 | names=月曜日/月,日曜日 | header=y年M月 -> 2026年12月 | yMMMd=2026年12月11日 | zero=0
pt-BR | first=SUNDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez. de 2026 | zero=0
pt-BR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez. de 2026 | zero=0
ar-EG | first=SATURDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر ٢٠٢٦ | zero=٠
ar-EG-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر ٢٠٢٦ | zero=٠
th-TH | first=SUNDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM G y -> ธันวาคม ค.ศ. 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
th-TH-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM G y -> ธันวาคม ค.ศ. 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
fa-IR | first=SATURDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
fa-IR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
en-US-u-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
millis=1796947200000
```

## emulator-5554 (API 36)
```
en-US | first=SUNDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-rg-gbzzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-GB | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
en-GB-u-fw-mon | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
en-GB-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=11 Dec 2026 | zero=0
de-DE-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd.MM.yy | dec11=11.12.26 | names=Montag/M,Sonntag | header=MMMM y -> Dezember 2026 | yMMMd=11. Dez. 2026 | zero=0
ja-JP | first=SUNDAY | chrono=ISO | short=y/MM/dd | dec11=2026/12/11 | names=月曜日/月,日曜日 | header=y年M月 -> 2026年12月 | yMMMd=2026年12月11日 | zero=0
ja-JP-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=y/MM/dd | dec11=2026/12/11 | names=月曜日/月,日曜日 | header=y年M月 -> 2026年12月 | yMMMd=2026年12月11日 | zero=0
pt-BR | first=SUNDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez. de 2026 | zero=0
pt-BR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez. de 2026 | zero=0
ar-EG | first=SATURDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر ٢٠٢٦ | zero=٠
ar-EG-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر ٢٠٢٦ | zero=٠
th-TH | first=SUNDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM y -> ธันวาคม 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
th-TH-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM y -> ธันวาคม 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
fa-IR | first=SATURDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
fa-IR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
en-US-u-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
millis=1796947200000
```

## Reading

- **API 32:** `-u-fw-mon` has no effect (en-US stays SUNDAY). `-u-rg-gbzzzz`, or `-u-rg-dezzzz`, gives MONDAY.
- **API 36:** both `fw` and `rg` give MONDAY.
- **Other outputs:** adding `rg-gbzzzz` (with `fw-mon`) leaves the SHORT pattern, the formatted date, the names, the header, `yMMMd`, the digits and the chronology identical to the base locale, for every locale tested on both APIs. For en-US the pattern stays `M/d/yy` (Dec 11 is 12/11/26, so the Material input reads MM/DD/YYYY). For en-GB it stays `dd/MM/y` (11/12/2026).
- **th-TH header:** on API 32 the th-TH header shows the era (`MMMM G y`) with or without `rg`, so `rg` does not change it.
