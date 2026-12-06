import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.chrono.Chronology;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DecimalStyle;
import java.time.format.FormatStyle;
import java.time.format.TextStyle;
import java.time.temporal.WeekFields;
import java.util.Locale;

public class P003Probe {
    public static void main(String[] args) {
        String[] tags = args.length > 0 ? args : new String[] {
            "en-US", "en-US-u-fw-mon", "en-US-u-rg-gbzzzz", "en-US-u-fw-mon-rg-gbzzzz",
            "en-GB", "en-GB-u-fw-mon", "en-GB-u-fw-mon-rg-gbzzzz",
            "de-DE-u-fw-mon-rg-gbzzzz", "ja-JP", "ja-JP-u-fw-mon-rg-gbzzzz",
            "pt-BR", "pt-BR-u-fw-mon-rg-gbzzzz", "ar-EG", "ar-EG-u-fw-mon-rg-gbzzzz",
            "th-TH", "th-TH-u-fw-mon-rg-gbzzzz", "fa-IR", "fa-IR-u-fw-mon-rg-gbzzzz",
            "en-US-u-rg-dezzzz", "en-US-u-fw-mon-rg-dezzzz"
        };
        LocalDate dec11 = LocalDate.of(2026, 12, 11);
        long millis = dec11.atStartOfDay().toEpochSecond(ZoneOffset.UTC) * 1000L;
        for (String tag : tags) {
            Locale l = Locale.forLanguageTag(tag);
            StringBuilder sb = new StringBuilder();
            sb.append(tag).append(" | first=").append(WeekFields.of(l).getFirstDayOfWeek());
            String shortPattern = DateTimeFormatterBuilder.getLocalizedDateTimePattern(
                FormatStyle.SHORT, null, Chronology.ofLocale(l), l);
            sb.append(" | chrono=").append(Chronology.ofLocale(l).getId());
            sb.append(" | short=").append(shortPattern);
            DateTimeFormatter f = DateTimeFormatter.ofPattern(shortPattern, l).withDecimalStyle(DecimalStyle.of(l));
            sb.append(" | dec11=").append(f.format(dec11));
            sb.append(" | names=").append(DayOfWeek.MONDAY.getDisplayName(TextStyle.FULL_STANDALONE, l))
              .append("/").append(DayOfWeek.MONDAY.getDisplayName(TextStyle.NARROW_STANDALONE, l))
              .append(",").append(DayOfWeek.SUNDAY.getDisplayName(TextStyle.FULL_STANDALONE, l));
            try {
                String ym = android.text.format.DateFormat.getBestDateTimePattern(l, "yMMMM");
                DateTimeFormatter hf = DateTimeFormatter.ofPattern(ym, l).withDecimalStyle(DecimalStyle.of(l));
                sb.append(" | header=").append(ym).append(" -> ").append(hf.format(dec11));
                String ymd = android.text.format.DateFormat.getBestDateTimePattern(l, "yMMMd");
                sb.append(" | yMMMd=").append(DateTimeFormatter.ofPattern(ymd, l).withDecimalStyle(DecimalStyle.of(l)).format(dec11));
            } catch (Throwable t) {
                sb.append(" | header=ERR ").append(t);
            }
            sb.append(" | zero=").append(DecimalStyle.of(l).getZeroDigit());
            System.out.println(sb);
        }
        System.out.println("millis=" + millis);
    }
}
