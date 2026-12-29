package local.receiptlens;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

import okhttp3.Cookie;
import okhttp3.HttpUrl;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;
import okio.BufferedSink;

/** Single-account client. Only called on the account worker, one request at a time. */
final class UjpClient {
    private static final String ORIGIN = "https://mojddv.ujp.gov.mk";
    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private static final HttpUrl API = HttpUrl.get(ORIGIN + "/api/");
    private final List<Cookie> cookies = new ArrayList<>();
    private final OkHttpClient http;
    private final SessionVault vault;
    private long pendingId;
    private Profile profile;
    private boolean authenticated;
    private boolean saved;

    static final class Profile {
        final String email, name;
        // Zero until PIN verification, or when restoring a pre-0.8 session.
        final long userId;
        // null means the session predates this field. Empty means UJP returned no account.
        final String bank;
        Profile(String email, String name, long userId, String bank) {
            this.email = email;
            this.name = name;
            this.userId = userId;
            this.bank = bank;
        }

        Profile withBank(String value) { return new Profile(email, name, userId, value); }
    }

    static final class Issue extends Exception {
        final int reason;
        final String code;
        Issue(int reason) { this(reason, ""); }
        Issue(int reason, String code) {
            this.reason = reason;
            this.code = code.matches("E[0-9]{4}") ? code : "";
        }
    }

    UjpClient(SessionVault vault, OkHttpClient.Builder transport) {
        this.vault = vault;
        http = transport.followRedirects(false).followSslRedirects(false)
                .retryOnConnectionFailure(false).callTimeout(20, TimeUnit.SECONDS)
                .connectTimeout(10, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build();
    }

    boolean isSaved() { return saved; }

    private static String displayName(JSONObject body) {
        return (body.optString("name", "") + " " + body.optString("surname", "")).trim();
    }

    private static String bankNumber(JSONObject body, String previous) {
        if (!body.has("transaction_account")) return previous;
        if (body.isNull("transaction_account")) return "";
        String value = body.optString("transaction_account").trim();
        return value.isEmpty() || value.matches("[0-9]{15}") ? value : null;
    }

    Profile login(String username, String password) throws Exception {
        forget();
        JSONObject body = request("loginepdd", new JSONObject().put("username", username)
                .put("password", password));
        if (!body.optBoolean("epdd_authenticated")) throw new Issue(R.string.invalid_login);
        if (!body.optBoolean("has_pin")) {
            forget();
            throw new Issue(R.string.setup_pin);
        }
        long id = body.getLong("epdd_id");
        if (id <= 0) throw new Issue(R.string.bad_response);
        pendingId = id;
        profile = new Profile(username, displayName(body), 0, bankNumber(body, null));
        return profile;
    }

    Profile verifyPin(String pin) throws Exception {
        if (pendingId == 0 || profile == null) throw new Issue(R.string.expired);
        JSONObject body = request("loginpin", new JSONObject().put("epdd_id", pendingId).put("pin", pin));
        if (!body.optBoolean("pin_authenticated")) throw new Issue(R.string.invalid_pin);
        String name = displayName(body);
        profile = new Profile(profile.email, name.isEmpty() ? profile.name : name,
                pendingId, bankNumber(body, profile.bank));
        pendingId = 0;
        authenticated = true;
        persist();
        return profile;
    }

    /** Change the PIN for the current login only. Success returns to the PIN challenge. */
    Profile changePin(String password, String newPin) throws Issue {
        if (profile == null || (!authenticated && pendingId <= 0)) throw new Issue(R.string.expired);
        if (password.trim().isEmpty()) throw new Issue(R.string.pin_password);
        if (!newPin.matches("[0-9]{4}")) throw new Issue(R.string.enter_pin);
        String email = profile.email;
        String name = profile.name;
        long id = authenticated ? profile.userId : pendingId;
        // A process death during the write must not restore the previous session.
        if (authenticated) {
            vault.clear();
            saved = false;
        }
        try {
            JSONObject result = request("changepin", new JSONObject().put("username", email)
                    .put("password", password).put("pin", newPin));
            if (Boolean.FALSE.equals(result.opt("changed_pin"))) throw new Issue(R.string.pin_rejected);
            if (!Boolean.TRUE.equals(result.opt("changed_pin"))) throw new Issue(R.string.pin_unknown);
            long returnedId = result.optLong("epdd_id", 0);
            if (id > 0 && returnedId > 0 && id != returnedId) throw new Issue(R.string.pin_unknown);
            if (id <= 0) id = returnedId;
        } catch (Issue failure) {
            if (failure.reason == R.string.pin_unknown || failure.reason == R.string.expired) forget();
            else if (authenticated) persist();
            throw failure;
        } catch (Exception failure) {
            forget();
            throw new Issue(R.string.pin_unknown);
        }
        // Keep no authenticated cookies or saved profile. Older sessions might lack an ID.
        forget();
        if (id <= 0) return null;
        pendingId = id;
        profile = new Profile(email, name, 0, null);
        return profile;
    }

    Profile restore() throws Exception {
        try {
            JSONObject account = vault.read();
            if (account == null) return null;
            profile = new Profile(account.getString("username"), account.getString("name"),
                    account.optLong("epdd_id", 0), bankNumber(account, null));
            JSONArray items = account.getJSONArray("cookies");
            cookies.clear();
            for (int i = 0; i < items.length(); ++i) {
                Cookie cookie = Cookie.parse(API, items.getString(i));
                if (cookie != null && cookie.expiresAt() > System.currentTimeMillis()) cookies.add(cookie);
            }
            if (cookies.isEmpty()) throw new JSONException("Expired session");
        } catch (Exception e) {
            forget();
            throw new Issue(R.string.expired);
        }
        JSONObject status = request("auth_check", null);
        if (!status.optBoolean("authenticated")) {
            forget();
            throw new Issue(R.string.expired);
        }
        long userId = profile.userId > 0 ? profile.userId : status.optLong("epdd_id", 0);
        profile = new Profile(profile.email, profile.name, userId, bankNumber(status, profile.bank));
        authenticated = true;
        persist();
        return profile;
    }

    Profile updateBank(String number, String password) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        if (!number.matches("[0-9]{15}")) throw new Issue(R.string.bank_invalid);
        if (number.equals(profile.bank)) throw new Issue(R.string.bank_same);
        if (password.trim().isEmpty()) throw new Issue(R.string.bank_password);
        try {
            JSONObject result = request("transaction_account", new JSONObject()
                    .put("password", password).put("transaction_account", number));
            if (Boolean.FALSE.equals(result.opt("changed"))) throw new Issue(R.string.bank_rejected);
            if (!Boolean.TRUE.equals(result.opt("changed"))) throw new Issue(R.string.bank_unknown);
        } catch (Issue failure) {
            if (failure.reason == R.string.bank_unknown) {
                // A lost reply could follow a successful write. Do not present stale data.
                profile = profile.withBank(null);
                persist();
            }
            throw failure;
        }
        profile = profile.withBank(number);
        persist();
        return profile;
    }

    QuarterReport quarter(int period) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        return new QuarterReport(request("report_quarterly", new JSONObject()
                .put("username", profile.email).put("year", period / 4).put("quarter", period % 4 + 1)));
    }

    QuarterReport monthly(int month) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        return QuarterReport.monthly(request("report_monthly", new JSONObject()
                .put("username", profile.email).put("year", month / 12).put("month", month % 12 + 1)));
    }

    List<DailyReport.Receipt> daily(String day, DailyReport.Receipt last) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        JSONObject body = new JSONObject().put("username", profile.email).put("report_date", day)
                .put("last_id", last == null ? JSONObject.NULL : last.id)
                .put("last_date", last == null ? JSONObject.NULL : last.created);
        return DailyReport.parse(request("report_daily", body).getJSONArray("results"));
    }

    void reportIrregularity(Irregularity draft) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        if (draft.invalidField() != 0) throw new Issue(R.string.incident_required);
        JSONObject result = request("report_irregularity", draft.payload(profile.email));
        // MojDDV uses HTTP 200. Also respect an explicit negative acknowledgement.
        for (String key : new String[]{"sent", "success"}) {
            if (!result.has(key)) continue;
            String value = result.optString(key);
            if ("false".equalsIgnoreCase(value) || "0".equals(value))
                throw new Issue(R.string.incident_rejected);
            if (!"true".equalsIgnoreCase(value) && !"ok".equalsIgnoreCase(value) && !"1".equals(value))
                throw new Issue(R.string.incident_unknown);
        }
    }

    String submit(BarcodeContent scan, int language) throws Exception {
        if (!authenticated) throw new Issue(R.string.expired);
        JSONObject result = request("barcode", new JSONObject()
                .put("barcode", scan.base64).put("language", language));
        if (result.isNull("companyName") || result.isNull("receiptDateTime") || result.isNull("turnover")
                || result.optString("companyName").trim().isEmpty()
                || result.optString("receiptDateTime").trim().isEmpty()
                || !Double.isFinite(result.optDouble("turnover")))
            throw new Issue(R.string.unknown_submission);
        return result.getString("companyName") + "\n" + result.getString("receiptDateTime")
                + "  ·  " + result.getString("turnover") + " MKD";
    }

    void logout() throws Issue {
        // Remove the durable session first, including when the server cannot be reached.
        vault.clear();
        saved = false;
        boolean hadSession = authenticated || profile != null;
        authenticated = false;
        try {
            if (hadSession && !cookies.isEmpty()) {
                JSONObject response = request("logoutpin", null);
                if (!response.optBoolean("pin_logout", true)) throw new Issue(R.string.local_logout);
            }
        } catch (Issue e) {
            if (e.reason != R.string.expired) throw new Issue(R.string.local_logout);
        } catch (Exception e) {
            throw new Issue(R.string.local_logout);
        } finally {
            forget();
        }
    }

    void forget() {
        authenticated = false;
        profile = null;
        pendingId = 0;
        saved = false;
        cookies.clear();
        vault.clear();
    }

    private void persist() {
        saved = false;
        try {
            JSONArray items = new JSONArray();
            for (Cookie c : cookies) {
                if (c.expiresAt() > System.currentTimeMillis()) items.put(c.toString());
            }
            if (items.length() == 0) { vault.clear(); return; }
            vault.save(new JSONObject().put("username", profile.email)
                    .put("epdd_id", profile.userId > 0 ? profile.userId : null)
                    .put("name", profile.name).put("transaction_account", profile.bank).put("cookies", items));
            saved = true;
        } catch (Exception e) {
            vault.clear();
        }
    }

    private JSONObject request(String route, JSONObject body) throws Exception {
        HttpUrl url = API.newBuilder().addPathSegment(route).build();
        Request.Builder builder = new Request.Builder().url(url).header("Accept", "application/json")
                .header("Cache-Control", "no-store");
        StringBuilder header = new StringBuilder();
        for (Cookie c : cookies) {
            if (c.matches(url) && c.expiresAt() > System.currentTimeMillis()) {
                if (header.length() > 0) header.append("; ");
                header.append(c.name()).append('=').append(c.value());
            }
        }
        if (header.length() > 0) builder.header("Cookie", header.toString());
        if (body != null) {
            // A one-shot body also prevents a follow-up POST on a retryable status.
            RequestBody content = RequestBody.create(body.toString(), JSON);
            builder.post(new RequestBody() {
                @Override public MediaType contentType() { return JSON; }
                @Override public long contentLength() throws IOException { return content.contentLength(); }
                @Override public boolean isOneShot() { return true; }
                @Override public void writeTo(BufferedSink out) throws IOException { content.writeTo(out); }
            });
        }
        boolean submit = route.equals("barcode");
        boolean bank = route.equals("transaction_account");
        boolean incident = route.equals("report_irregularity");
        boolean changePin = route.equals("changepin");
        int uncertain = changePin ? R.string.pin_unknown : incident ? R.string.incident_unknown : bank ? R.string.bank_unknown :
                submit ? R.string.unknown_submission : 0;
        try (Response response = http.newCall(builder.build()).execute()) {
            List<Cookie> incoming = Cookie.parseAll(url, response.headers());
            for (Cookie c : incoming) {
                cookies.removeIf(old -> old.name().equals(c.name()) && old.path().equals(c.path())
                        && old.domain().equals(c.domain()));
                if (c.expiresAt() > System.currentTimeMillis()) cookies.add(c);
            }
            if (authenticated && !changePin && !incoming.isEmpty()) persist();
            int status = response.code();
            JSONObject result;
            try {
                result = new JSONObject(response.body().string());
            } catch (JSONException e) {
                if (status == 200) throw new Issue(uncertain != 0 ? uncertain : R.string.bad_response);
                result = new JSONObject();
            }
            String code = result.isNull("err_code") ? "" : result.optString("err_code", "");
            if (status == 200 && code.isEmpty()) return result;
            if (route.equals("loginepdd") || route.equals("loginpin")) {
                if (status == 401 || status == 422 || !code.isEmpty())
                    throw new Issue(route.equals("loginpin") ? R.string.invalid_pin : R.string.invalid_login, code);
            }
            if (bank && (code.equals("E0021") || code.equals("E0022")))
                throw new Issue(R.string.bank_password, code);
            if (changePin && (code.equals("E0012") || code.equals("E0021") || code.equals("E0022")))
                throw new Issue(R.string.pin_password, code);
            if (status == 401 || code.equals("E0004") || code.equals("E0001") || code.equals("E0003")) {
                forget();
                throw new Issue(R.string.expired, code);
            }
            if (changePin) {
                if ((status >= 400 && status < 500 && status != 408) || (status == 200 && !code.isEmpty()))
                    throw new Issue(R.string.pin_rejected, code);
                throw new Issue(R.string.pin_unknown);
            }
            if (incident) {
                if (status == 413) throw new Issue(R.string.incident_too_large, code);
                if ((status >= 400 && status < 500) || !code.isEmpty())
                    throw new Issue(R.string.incident_rejected, code);
                throw new Issue(R.string.incident_unknown);
            }
            if (bank) {
                if (code.equals("E1001")) throw new Issue(R.string.bank_invalid, code);
                if (status == 422 || !code.isEmpty()) throw new Issue(R.string.bank_rejected, code);
                throw new Issue(R.string.bank_unknown);
            }
            if (submit) {
                if (code.equals("E2001")) throw new Issue(R.string.duplicate, code);
                if (status == 422 || !code.isEmpty()) throw new Issue(R.string.rejected, code);
                throw new Issue(R.string.unknown_submission);
            }
            throw new Issue(R.string.service_error, code);
        } catch (IOException e) {
            throw new Issue(uncertain != 0 ? uncertain : R.string.network_error);
        }
    }
}
