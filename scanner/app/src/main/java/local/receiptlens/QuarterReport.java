package local.receiptlens;

import org.json.JSONException;
import org.json.JSONObject;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Calendar;
import java.util.TimeZone;

/** Money in the report is in hundredths of a denar except for max_vat_return. */
final class QuarterReport {
    static final int FIRST = 2019 * 4 + 2;
    final long turnover, vat, domestic, other, legacy, refund;
    final Long limit;
    final int receipts;
    final boolean split;

    static int current() {
        Calendar now = Calendar.getInstance(TimeZone.getTimeZone("Europe/Skopje"));
        return now.get(Calendar.YEAR) * 4 + now.get(Calendar.MONTH) / 3;
    }

    QuarterReport(JSONObject data) throws JSONException {
        this(data, false);
    }

    static QuarterReport monthly(JSONObject data) throws JSONException {
        return new QuarterReport(data, true);
    }

    private QuarterReport(JSONObject data, boolean monthly) throws JSONException {
        turnover = number(data, "turnover", 0);
        vat = number(data, "totalVat", 0);
        receipts = Math.toIntExact(number(data, "numReceipts", 0));
        split = !data.isNull("vatReturnMk") && !data.isNull("vatReturnNotMk");
        domestic = split ? number(data, "vatReturnMk", 0) : 0;
        other = split ? number(data, "vatReturnNotMk", 0) : 0;
        legacy = data.isNull("vatReturn15") ? 0 : number(data, "vatReturn15", 0);
        refund = !monthly && split ? Math.addExact(Math.addExact(domestic, other), legacy)
                : number(data, "vatReturn", 0);
        limit = monthly || data.isNull("max_vat_return") ? null : number(data, "max_vat_return", 2);
        if (receipts < 0 || (limit != null && limit < 0)) throw new JSONException("Invalid report");
    }

    private static long number(JSONObject data, String name, int scale) throws JSONException {
        try {
            return new BigDecimal(data.getString(name)).movePointRight(scale).longValueExact();
        } catch (NumberFormatException | ArithmeticException e) {
            throw new JSONException("Invalid amount");
        }
    }

    long remaining() {
        return limit == null ? 0 : Math.max(0, limit - Math.max(0, refund));
    }

    long excess() {
        return limit == null ? 0 : Math.max(0, refund - limit);
    }

    static String mkd(long hundredths, boolean whole) {
        return BigDecimal.valueOf(hundredths, 2).setScale(whole ? 0 : 2, RoundingMode.HALF_UP)
                .toPlainString() + " MKD";
    }
}
