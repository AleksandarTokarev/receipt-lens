package local.receiptlens;

import org.json.JSONArray;
import org.json.JSONException;

import java.math.BigDecimal;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/** Receipts are grouped by scan day. Issue time and the paging timestamp are distinct. */
final class DailyReport {
    static final int BATCH = 100;
    static final int MAX_PAGES = 20;
    static final String FIRST_DAY = "2019-07-01";
    final List<Receipt> rows = new ArrayList<>();
    private final Set<String> seen = new HashSet<>();
    boolean more = true;

    static Calendar now() {
        return Calendar.getInstance(TimeZone.getTimeZone("Europe/Skopje"), Locale.ROOT);
    }

    static String today() {
        Calendar now = now();
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.ROOT);
        format.setTimeZone(now.getTimeZone());
        return format.format(now.getTime());
    }

    static int currentMonth() {
        Calendar now = now();
        return now.get(Calendar.YEAR) * 12 + now.get(Calendar.MONTH);
    }

    static final class Receipt {
        final Object id, created;
        final String company, issued, turnover;
        final boolean voided;

        Receipt(JSONArray row) throws JSONException {
            id = row.get(0);
            created = row.get(1);
            if (!cursorValue(id) || !cursorValue(created) || row.isNull(2) || row.isNull(4))
                throw new JSONException("Invalid receipt");
            company = row.getString(2).trim();
            String stamp = row.isNull(3) ? "" : row.getString(3).trim();
            issued = stamp.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}.*")
                    ? displayDate(stamp) + (stamp.length() >= 19 ? "  " + stamp.substring(11, 19) : "")
                    : stamp;
            voided = row.optInt(5, 0) == 1;
            try {
                // Daily turnover is already in denars, unlike the monthly totals.
                BigDecimal amount = new BigDecimal(row.getString(4)).setScale(2);
                if (voided) amount = amount.abs().negate();
                turnover = amount.toPlainString() + " MKD";
            } catch (ArithmeticException | NumberFormatException badAmount) {
                throw new JSONException("Invalid turnover");
            }
        }

        private static boolean cursorValue(Object value) {
            return value instanceof Number || (value instanceof String s && !s.trim().isEmpty());
        }
    }

    static String displayDate(String iso) {
        return iso.substring(8, 10) + "." + iso.substring(5, 7) + "." + iso.substring(0, 4);
    }

    static List<Receipt> parse(JSONArray results) throws JSONException {
        List<Receipt> page = new ArrayList<>();
        for (int i = 0; i < results.length(); i++) page.add(new Receipt(results.getJSONArray(i)));
        return page;
    }

    Receipt last() { return rows.isEmpty() ? null : rows.get(rows.size() - 1); }

    void append(List<Receipt> page, int target) {
        int before = rows.size();
        for (Receipt row : page) {
            if (seen.add(row.id + "\n" + row.created)) rows.add(row);
            if (rows.size() >= target) break;
        }
        // UJP signals completion with an empty page. Stop if it repeats a cursor too.
        more = rows.size() > before;
    }
}
