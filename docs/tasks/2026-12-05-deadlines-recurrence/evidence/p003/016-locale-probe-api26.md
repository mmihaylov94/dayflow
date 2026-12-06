# 016 Locale probe on API 26 (Android 8.0)

This follows the critique disposition Q-1. The coordinator ran the same probe dex as [014](014-locale-probe.md) on emulator-5558 (AVD Dayflow_API_26, Google APIs x86_64, API 26, en-US), created for this check. The run was at about 2026-12-06 08:00 EET (machine clock), with the same `app_process` command. The dex was removed afterwards.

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
pt-BR | first=SUNDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez de 2026 | zero=0
pt-BR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=dd/MM/y | dec11=11/12/2026 | names=segunda-feira/S,domingo | header=MMMM 'de' y -> dezembro de 2026 | yMMMd=11 de dez de 2026 | zero=0
ar-EG | first=SATURDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر، ٢٠٢٦ | zero=٠
ar-EG-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d‏/M‏/y | dec11=١١‏/١٢‏/٢٠٢٦ | names=الاثنين/ن,الأحد | header=MMMM y -> ديسمبر ٢٠٢٦ | yMMMd=١١ ديسمبر، ٢٠٢٦ | zero=٠
th-TH | first=SUNDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM G y -> ธันวาคม ค.ศ. 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
th-TH-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=d/M/yy | dec11=11/12/26 | names=วันจันทร์/จ,วันอาทิตย์ | header=MMMM G y -> ธันวาคม ค.ศ. 2026 | yMMMd=11 ธ.ค. 2026 | zero=0
fa-IR | first=SATURDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
fa-IR-u-fw-mon-rg-gbzzzz | first=MONDAY | chrono=ISO | short=y/M/d | dec11=۲۰۲۶/۱۲/۱۱ | names=دوشنبه/د,یکشنبه | header=MMMM y -> دسامبر ۲۰۲۶ | yMMMd=۱۱ دسامبر ۲۰۲۶ | zero=۰
en-US-u-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
en-US-u-fw-mon-rg-dezzzz | first=MONDAY | chrono=ISO | short=M/d/yy | dec11=12/11/26 | names=Monday/M,Sunday | header=MMMM y -> December 2026 | yMMMd=Dec 11, 2026 | zero=0
millis=1796947200000
```

## Reading

The result matches API 32:

- `-u-fw-mon` has no effect (en-US stays SUNDAY), while `-u-rg-gbzzzz` gives MONDAY.
- Adding `fw-mon-rg-gbzzzz` leaves every other measured output identical to the base locale: the SHORT pattern (en-US `M/d/yy`, so Dec 11 is 12/11/26; en-GB `dd/MM/y`, so 11/12/2026), the formatted date, the names, the header, `yMMMd`, the digits and the chronology.
- API 27–31 lie between two measured levels with the same result but were not run.
