package local.receiptlens;

import android.app.Application;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.method.PasswordTransformationMethod;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.EditText;
import android.widget.RadioButton;
import android.widget.TextView;
import androidx.lifecycle.ViewModel;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.runner.lifecycle.ActivityLifecycleCallback;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public final class AccountTest {
    private final Application app = (Application) InstrumentationRegistry.getInstrumentation()
            .getTargetContext().getApplicationContext();
    private final SessionVault vault = new SessionVault(new File(app.getCacheDir(), "test-session.dat"));
    private final ArrayDeque<Response.Builder> replies = new ArrayDeque<>();
    private final List<Request> requests = new ArrayList<>();
    private static final String EMAIL = "example@example.invalid";
    private static final String REPORT = "{\"turnover\":5978000,\"totalVat\":675833,\"vatReturn\":77977,"
            + "\"numReceipts\":60,\"vatReturn15\":0,\"vatReturnMk\":20785,"
            + "\"vatReturnNotMk\":57192,\"max_vat_return\":2100}";

    // The interceptor always ends the chain. No socket is opened, even on a missing fixture.
    private UjpClient client() {
        return new UjpClient(vault, new OkHttpClient.Builder().addInterceptor(chain -> {
            Request req = chain.request();
            assertEquals("https", req.url().scheme());
            assertEquals("mojddv.ujp.gov.mk", req.url().host());
            requests.add(req);
            if (replies.isEmpty()) throw new IOException("Simulated lost response");
            return replies.remove().request(req).build();
        }));
    }

    private Response.Builder reply(int status, String json) {
        Response.Builder b = new Response.Builder().code(status).message("Test")
                .protocol(Protocol.HTTP_1_1).body(ResponseBody.create(json, MediaType.get("application/json")));
        replies.add(b);
        return b;
    }

    private void loginResponses() {
        reply(200, "{\"epdd_authenticated\":true,\"epdd_id\":42,\"has_pin\":true,\"name\":\"Demo\"}")
                .header("Set-Cookie", "test=phase-one; Path=/; Secure; HttpOnly");
        reply(200, "{\"pin_authenticated\":true,\"name\":\"Demo\",\"surname\":\"Reader\"}")
                .header("Set-Cookie", "test=phase-two; Path=/; Secure; HttpOnly");
    }

    private UjpClient signedIn() throws Exception {
        UjpClient api = client();
        loginResponses();
        api.login(EMAIL, "fake password");
        assertNull(vault.read());
        assertEquals("Demo Reader", api.verifyPin("0123").name);
        assertEquals("/api/loginepdd", requests.get(0).url().encodedPath());
        assertEquals("/api/loginpin", requests.get(1).url().encodedPath());
        assertEquals("test=phase-one", requests.get(1).header("Cookie"));
        assertEquals("0123", body(1).getString("pin"));
        assertEquals(42, body(1).getInt("epdd_id"));
        return api;
    }

    private JSONObject body(int index) throws Exception {
        Buffer buffer = new Buffer();
        requests.get(index).body().writeTo(buffer);
        return new JSONObject(buffer.readUtf8());
    }

    @Before @After public void clear() { vault.clear(); }

    private static TextView find(View v, String label) {
        if (v instanceof TextView t && label.contentEquals(t.getText())) return t;
        if (v instanceof ViewGroup group) {
            for (int i = 0; i < group.getChildCount(); i++) {
                TextView found = find(group.getChildAt(i), label);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static TextView label(MainActivity activity, int id) {
        return find(activity.findViewById(R.id.panel), activity.getString(id));
    }

    private static void checkProfile(MainActivity host, String userId) {
        View panel = host.findViewById(R.id.panel);
        assertNotNull(find(panel, host.getString(R.string.app_version, BuildConfig.VERSION_NAME)));
        if (userId == null) {
            assertNull(label(host, R.string.user_id));
        } else {
            assertNotNull(label(host, R.string.user_id));
            assertNotNull(find(panel, userId));
            assertNotNull(find(panel, EMAIL));
        }
    }

    private static void waitForWorker(LensModel model) throws Exception {
        for (int i = 0; i < 200; ++i) {
            AtomicReference<LensModel.Job> job = new AtomicReference<>();
            InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> job.set(model.busy));
            if (job.get() == null) return;
            Thread.sleep(25);
        }
        fail("Account worker timed out");
    }

    private static void chooseDialogAction(String id) throws Exception {
        var ui = InstrumentationRegistry.getInstrumentation().getUiAutomation();
        for (int i = 0; i < 80; ++i) {
            AccessibilityNodeInfo root = ui.getRootInActiveWindow();
            if (root != null) {
                for (AccessibilityNodeInfo node : root.findAccessibilityNodeInfosByViewId("android:id/" + id)) {
                    if (node.performAction(AccessibilityNodeInfo.ACTION_CLICK)) return;
                }
            }
            Thread.sleep(50);
        }
        fail("Missing dialog action " + id);
    }

    private ActivityLifecycleCallback injectModel(AtomicReference<LensModel> holder) {
        // Install the stub in this activity's ViewModelStore before MainActivity.onCreate().
        return (activity, stage) -> {
            if (stage != Stage.PRE_ON_CREATE || !(activity instanceof MainActivity host)) return;
            holder.set(new ViewModelProvider(host.getViewModelStore(), new ViewModelProvider.Factory() {
                @Override public <T extends ViewModel> T create(Class<T> type) {
                    return type.cast(new LensModel(app, client()));
                }
            }).get(LensModel.class));
        };
    }

    @Test public void changeLanguageKeepsReceiptAndAccount() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var holder = new AtomicReference<LensModel>();
        var inject = injectModel(holder);
        var registry = ActivityLifecycleMonitorRegistry.getInstance();
        var prefs = app.getSharedPreferences("display", Application.MODE_PRIVATE);
        String original = prefs.getString("language", null);
        signedIn();
        reply(200, "{\"authenticated\":true}");
        AppLanguage.EN.save(app);
        instrumentation.runOnMainSync(() -> registry.addLifecycleCallback(inject));
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            LensModel model = holder.get();
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertEquals(EMAIL, model.account.email);
                host.findViewById(R.id.tab_config).performClick();
                model.scan = new BarcodeContent("language-test".getBytes(), false, false);
                assertEquals("App language", label(host, R.string.app_language).getText().toString());
                assertTrue(((RadioButton) label(host, R.string.language_en)).isChecked());
                label(host, R.string.language_mk).performClick();
            });
            instrumentation.waitForIdleSync();
            scenario.onActivity(host -> {
                assertSame(model, holder.get());
                assertEquals(AppLanguage.MK, AppLanguage.read(app));
                assertTrue(host.findViewById(R.id.tab_config).isSelected());
                assertEquals("Поставки", ((TextView) host.findViewById(R.id.tab_config)).getText().toString());
                assertTrue(((RadioButton) label(host, R.string.language_mk)).isChecked());
                host.select(LensModel.Tab.PROFILE);
                checkProfile(host, "42");
                assertNotNull(find(host.findViewById(R.id.panel), "Кориснички број"));
                host.findViewById(R.id.tab_scan).performClick();
                assertNotNull(find(host.findViewById(R.id.panel), "language-test"));
                assertNotNull(label(host, R.string.submit));
                host.findViewById(R.id.tab_config).performClick();
                label(host, R.string.language_en).performClick();
            });
            instrumentation.waitForIdleSync();
            scenario.onActivity(host -> {
                assertSame(model, holder.get());
                assertEquals(AppLanguage.EN, AppLanguage.read(app));
                assertEquals("Config", ((TextView) host.findViewById(R.id.tab_config)).getText().toString());
                assertTrue(((RadioButton) label(host, R.string.language_en)).isChecked());
                assertEquals(EMAIL, model.account.email);
                host.select(LensModel.Tab.PROFILE);
                checkProfile(host, "42");
                assertNotNull(find(host.findViewById(R.id.panel), "User ID"));
                assertEquals(3, requests.size());
            });
        } finally {
            instrumentation.runOnMainSync(() -> registry.removeLifecycleCallback(inject));
            prefs.edit().putString("language", original).apply();
        }
    }

    @Test public void offlineToProfileToSubmissionAndReport() throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var holder = new AtomicReference<LensModel>();
        var inject = injectModel(holder);
        var registry = ActivityLifecycleMonitorRegistry.getInstance();
        instrumentation.runOnMainSync(() -> registry.addLifecycleCallback(inject));
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            LensModel model = holder.get();
            assertNotNull(model);
            waitForWorker(model);
            loginResponses();
            scenario.onActivity(host -> {
                host.select(LensModel.Tab.PROFILE);
                model.scan = new BarcodeContent("offline-test".getBytes(), false, false);
                host.select(LensModel.Tab.SCAN);
                assertNotNull(find(host.findViewById(R.id.panel), "offline-test"));
                assertNull(label(host, R.string.submit));
                label(host, R.string.go_login).performClick();
                checkProfile(host, null);
                ((EditText) host.findViewById(R.string.identity)).setText(EMAIL);
                ((EditText) host.findViewById(R.string.password)).setText("fake password");
                label(host, R.string.continue_login).performClick();
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                checkProfile(host, null);
                ((EditText) host.findViewById(R.string.pin)).setText("0123");
                label(host, R.string.login).performClick();
            });
            waitForWorker(model);
            reply(200, "{\"companyName\":\"Demo Market\",\"receiptDateTime\":\"2026-11-01\",\"turnover\":245}");
            scenario.onActivity(host -> {
                checkProfile(host, "42");
                label(host, R.string.back_receipt).performClick();
                assertNotNull(label(host, R.string.submit));
                assertEquals(2, requests.size());
                label(host, R.string.submit).performClick();
            });
            chooseDialogAction("button2");
            instrumentation.waitForIdleSync();
            assertEquals(2, requests.size());
            scenario.onActivity(host -> label(host, R.string.submit).performClick());
            chooseDialogAction("button1");
            instrumentation.waitForIdleSync();
            waitForWorker(model);
            reply(200, REPORT);
            scenario.onActivity(host -> {
                assertEquals(3, requests.size());
                model.submit(1);
                assertEquals(3, requests.size());
                assertNotNull(label(host, R.string.registered));
                assertNull(label(host, R.string.submit));
                label(host, R.string.view_reports).performClick();
            });
            waitForWorker(model);
            reply(200, "{\"pin_logout\":true}");
            scenario.onActivity(host -> {
                assertNotNull(find(host.findViewById(R.id.panel), "1320 MKD"));
                assertNotNull(find(host.findViewById(R.id.panel), "60"));
                host.select(LensModel.Tab.PROFILE);
                label(host, R.string.logout).performClick();
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertNotNull(label(host, R.string.logged_out));
                checkProfile(host, null);
                assertNull(find(host.findViewById(R.id.panel), "42"));
                assertNull(model.account);
                assertNull(model.scan);
                assertNull(model.report);
            });
            assertNull(vault.read());
        } finally {
            instrumentation.runOnMainSync(() -> registry.removeLifecycleCallback(inject));
        }
    }

    @Test public void legacySessionCanRestoreWithoutIdAndPickItUpWhenAvailable() throws Exception {
        signedIn();
        JSONObject old = vault.read();
        assertEquals(42L, old.getLong("epdd_id"));
        old.remove("epdd_id");
        vault.save(old);
        reply(200, "{\"authenticated\":true}");
        assertEquals(0L, client().restore().userId);
        assertFalse(vault.read().has("epdd_id"));
        reply(200, "{\"authenticated\":true,\"epdd_id\":42}");
        assertEquals(42L, client().restore().userId);
        assertEquals(42L, vault.read().getLong("epdd_id"));
    }

    @Test public void encryptedRestoreRotationLogout() throws Exception {
        UjpClient original = signedIn();
        assertTrue(original.isSaved());
        String stored = vault.read().toString();
        assertFalse(stored.contains("fake password"));
        assertFalse(stored.contains("0123"));
        assertFalse(stored.contains("phase-one"));
        UjpClient restored = client();
        reply(200, "{\"authenticated\":true}").header("Set-Cookie", "test=rotated; Secure; Path=/");
        UjpClient.Profile profile = restored.restore();
        assertEquals(EMAIL, profile.email);
        assertEquals(42L, profile.userId);
        assertEquals("test=phase-two", requests.get(2).header("Cookie"));
        assertEquals("/api/auth_check", requests.get(2).url().encodedPath());
        assertTrue(vault.read().toString().contains("rotated"));
        reply(200, "{\"pin_logout\":true}");
        restored.logout();
        assertEquals("/api/logoutpin", requests.get(3).url().encodedPath());
        assertEquals("test=rotated", requests.get(3).header("Cookie"));
        assertNull(vault.read());
        assertNull(client().restore());
    }

    @Test public void screenshotQuarterAndRounding() throws Exception {
        UjpClient api = signedIn();
        reply(200, REPORT);
        QuarterReport q = api.quarter(2026 * 4 + 3);
        assertEquals("/api/report_quarterly", requests.get(2).url().encodedPath());
        assertEquals(2026, body(2).getInt("year"));
        assertEquals(4, body(2).getInt("quarter"));
        assertEquals(EMAIL, body(2).getString("username"));
        assertEquals("780 MKD", QuarterReport.mkd(q.refund, true));
        assertEquals("1320 MKD", QuarterReport.mkd(q.remaining(), true));
        assertEquals("59780.00 MKD", QuarterReport.mkd(q.turnover, false));
        assertEquals("6758.33 MKD", QuarterReport.mkd(q.vat, false));
        assertEquals("207.85 MKD", QuarterReport.mkd(q.domestic, false));
        assertEquals("571.92 MKD", QuarterReport.mkd(q.other, false));
        assertEquals(60, q.receipts);
        QuarterRing ring = new QuarterRing(app, q);
        assertEquals(9.9, ring.percent(0), .05);
        assertEquals(27.2, ring.percent(1), .05);
        assertEquals(62.9, ring.percent(3), .05);
    }

    @Test public void missingLimitAndExcess() throws Exception {
        JSONObject data = new JSONObject(REPORT);
        data.remove("max_vat_return");
        assertNull(new QuarterReport(data).limit);
        data.put("max_vat_return", 700);
        QuarterReport report = new QuarterReport(data);
        assertEquals(0, report.remaining());
        assertEquals(7977, report.excess());
        data.remove("vatReturnNotMk");
        assertEquals(77977, new QuarterReport(data).refund);
    }

    @Test public void originalBytesOnlyAndDuplicate() throws Exception {
        UjpClient api = signedIn();
        BarcodeContent b = new BarcodeContent(new byte[]{0,1,127,-128,-1,29},true,true);
        assertNull(b.text);
        assertEquals("AAF/gP8d", b.base64);
        reply(200, "{\"companyName\":\"Demo Market\",\"receiptDateTime\":\"2026-11-01\",\"turnover\":245}");
        assertTrue(api.submit(b, 1).contains("Demo Market"));
        assertEquals("/api/barcode", requests.get(2).url().encodedPath());
        assertEquals(2, body(2).length());
        assertEquals(1, body(2).getInt("language"));
        assertEquals(b.base64, body(2).getString("barcode"));
        assertTrue(requests.get(2).body().isOneShot());
        reply(422, "{\"err_code\":\"E2001\",\"owner\":true}");
        assertEquals(R.string.duplicate, assertThrows(UjpClient.Issue.class, () -> api.submit(b, 0)).reason);
        assertEquals(4, requests.size());
    }

    @Test public void timeoutsAndWrongResponsesCannotConfirmSubmission() throws Exception {
        UjpClient api = signedIn();
        BarcodeContent b = new BarcodeContent("Demo".getBytes(),false,false);
        assertEquals("Demo", b.text);
        assertEquals(R.string.unknown_submission,
                assertThrows(UjpClient.Issue.class, () -> api.submit(b, 0)).reason);
        assertEquals(3, requests.size());
        reply(200, "{}");
        assertEquals(R.string.unknown_submission,
                assertThrows(UjpClient.Issue.class, () -> api.submit(b, 0)).reason);
        assertEquals(R.string.local_logout, assertThrows(UjpClient.Issue.class, api::logout).reason);
        assertNull(vault.read());
    }

    // Synthetic numbers include leading zeroes so an accidental numeric conversion is visible.
    private static final String BANK = "00000" + "00000" + "00001";
    private static final String OTHER_BANK = "00000" + "00000" + "00002";
    private static final String MONTH = "{\"turnover\":250050,\"totalVat\":10834,\"vatReturn\":1451,"
            + "\"numReceipts\":3,\"vatReturn15\":0,\"vatReturnMk\":1000,\"vatReturnNotMk\":450}";

    private UjpClient signedInWithBank() throws Exception {
        UjpClient api = client();
        reply(200, "{\"epdd_authenticated\":true,\"epdd_id\":12345678,\"has_pin\":true,\"name\":\"Demo\"}")
                .header("Set-Cookie", "test=phase-one; Path=/; Secure; HttpOnly");
        reply(200, new JSONObject().put("pin_authenticated", true).put("transaction_account", BANK).toString())
                .header("Set-Cookie", "test=phase-two; Path=/; Secure; HttpOnly");
        api.login(EMAIL, "fake password");
        assertEquals(BANK, api.verifyPin("0123").bank);
        return api;
    }

    @Test public void bankRequiresExplicitSuccessAndRestoresEncryptedNumber() throws Exception {
        UjpClient api = signedInWithBank();
        assertEquals(BANK, vault.read().getString("transaction_account"));
        assertEquals(R.string.bank_invalid, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank("123", "demo")).reason);
        assertEquals(R.string.bank_same, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank(BANK, "demo")).reason);
        assertEquals(R.string.bank_password, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank(OTHER_BANK, "  ")).reason);
        assertEquals(2, requests.size());
        reply(422, "{\"err_code\":\"E0022\"}");
        assertEquals(R.string.bank_password, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank(OTHER_BANK, "demo")).reason);
        reply(200, "{\"changed\":false}");
        assertEquals(R.string.bank_rejected, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank(OTHER_BANK, "demo")).reason);
        assertEquals(BANK, vault.read().getString("transaction_account"));
        reply(200, "{\"changed\":true}");
        assertEquals(OTHER_BANK, api.updateBank(OTHER_BANK, "demo recheck").bank);
        assertEquals("/api/transaction_account", requests.get(4).url().encodedPath());
        assertEquals("POST", requests.get(4).method());
        assertEquals("test=phase-two", requests.get(4).header("Cookie"));
        assertTrue(requests.get(4).body().isOneShot());
        assertEquals(2, body(4).length());
        assertEquals("demo recheck", body(4).getString("password"));
        assertEquals(OTHER_BANK, body(4).getString("transaction_account"));
        assertFalse(vault.read().toString().contains("demo recheck"));
        reply(200, "{\"authenticated\":true}");
        assertEquals(OTHER_BANK, client().restore().bank);
    }

    @Test public void bankLostResponseDoesNotRetryOrShowStaleNumber() throws Exception {
        UjpClient api = signedInWithBank();
        assertEquals(R.string.bank_unknown, assertThrows(UjpClient.Issue.class,
                () -> api.updateBank(OTHER_BANK, "demo")).reason);
        assertEquals(3, requests.size());
        assertFalse(vault.read().has("transaction_account"));
        reply(200, "{\"authenticated\":true}");
        UjpClient restored = client();
        assertNull(restored.restore().bank);
        reply(200, "{}");
        assertEquals(R.string.bank_unknown, assertThrows(UjpClient.Issue.class,
                () -> restored.updateBank(OTHER_BANK, "demo")).reason);
        reply(401, "{\"err_code\":\"E0004\"}");
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> restored.updateBank(OTHER_BANK, "demo")).reason);
        assertNull(vault.read());
    }

    @Test public void oldSessionCanRefreshBankAndExplicitNullAllowsAddingOne() throws Exception {
        signedIn();
        reply(200, "{\"authenticated\":true}");
        assertNull(client().restore().bank);
        reply(200, new JSONObject().put("authenticated",true).put("transaction_account", BANK).toString());
        assertEquals(BANK, client().restore().bank);
        reply(200, "{\"authenticated\":true,\"transaction_account\":null}");
        assertEquals("", client().restore().bank);
        assertEquals("", vault.read().getString("transaction_account"));
    }

    @Test public void monthlyUsesCalendarMonthAndExactReportedCents() throws Exception {
        UjpClient api = signedIn();
        reply(200, MONTH);
        QuarterReport report = api.monthly(2024 * 12 + 11);
        assertEquals("/api/report_monthly", requests.get(2).url().encodedPath());
        assertEquals(EMAIL, body(2).getString("username"));
        assertEquals(12, body(2).getInt("month"));
        assertEquals(2024, body(2).getInt("year"));
        assertEquals(3, body(2).length());
        assertEquals("14.51 MKD", QuarterReport.mkd(report.refund, false));
        assertEquals("2500.50 MKD", QuarterReport.mkd(report.turnover, false));
        assertEquals("108.34 MKD", QuarterReport.mkd(report.vat, false));
        assertNull(report.limit);
        assertEquals(3, report.receipts);
        reply(200, MONTH);
        api.monthly(2025 * 12);
        assertEquals(1, body(3).getInt("month"));
    }

    private String dailyPage(int first, int count) throws Exception {
        org.json.JSONArray rows = new org.json.JSONArray();
        for (int n = first; n < first + count; ++n) {
            rows.put(new org.json.JSONArray().put(n).put("cursor-" + n).put("Demo shop " + n)
                    .put("2024-02-28T16:09:08.000Z").put("31.50").put(n == 2 ? 1 : 0).put(0));
        }
        return new JSONObject().put("results", rows).toString();
    }

    @Test public void dailyUsesUnmodifiedCursorsIssueTimeAndSignedDenars() throws Exception {
        UjpClient api = signedIn();
        String date = "2024-02-29";
        reply(200, dailyPage(1, 5));
        DailyReport day = new DailyReport();
        day.append(api.daily(date, null), 100);
        assertEquals("/api/report_daily", requests.get(2).url().encodedPath());
        assertEquals(EMAIL, body(2).getString("username"));
        assertEquals(date, body(2).getString("report_date"));
        assertTrue(body(2).has("last_id") && body(2).isNull("last_id"));
        assertTrue(body(2).has("last_date") && body(2).isNull("last_date"));
        assertEquals(4, body(2).length());
        assertEquals("31.50 MKD", day.rows.get(0).turnover);
        assertEquals("-31.50 MKD", day.rows.get(1).turnover);
        assertEquals("28.02.2024  16:09:08", day.rows.get(0).issued);
        reply(200, dailyPage(5, 3));
        day.append(api.daily(date, day.last()), 100);
        assertEquals(5, body(3).get("last_id"));
        assertEquals("cursor-5", body(3).getString("last_date"));
        assertEquals(7, day.rows.size());
        reply(200, dailyPage(5, 3));
        day.append(api.daily(date, day.last()), 100);
        assertEquals(7, day.rows.size());
        assertFalse(day.more);
    }

    private interface ActivityCheck {
        void verify(ActivityScenario<MainActivity> scenario, LensModel model) throws Exception;
    }

    private void withProfile(ActivityCheck check) throws Exception {
        signedInWithBank();
        reply(200, "{\"authenticated\":true}");
        withActivity(check);
    }

    private void withActivity(ActivityCheck check) throws Exception {
        var instrumentation = InstrumentationRegistry.getInstrumentation();
        var holder = new AtomicReference<LensModel>();
        var registry = ActivityLifecycleMonitorRegistry.getInstance();
        var inject = injectModel(holder);
        instrumentation.runOnMainSync(() -> registry.addLifecycleCallback(inject));
        try (ActivityScenario<MainActivity> scenario = ActivityScenario.launch(MainActivity.class)) {
            waitForWorker(holder.get());
            check.verify(scenario, holder.get());
        } finally {
            instrumentation.runOnMainSync(() -> registry.removeLifecycleCallback(inject));
        }
    }

    @Test public void bankReviewCancelAndConfirm() throws Exception {
        withProfile((scenario, model) -> {
            scenario.onActivity(host -> {
                host.select(LensModel.Tab.PROFILE);
                assertNotNull(find(host.findViewById(R.id.panel), BANK));
                label(host, R.string.bank_edit).performClick();
                EditText input = host.findViewById(R.string.bank_number);
                assertEquals(BANK, input.getText().toString());
                assertFalse(input.isSaveEnabled());
                input.setText("123");
                label(host, R.string.bank_review).performClick();
                assertNotNull(input.getError());
                input.setText(OTHER_BANK);
                EditText password = host.findViewById(R.string.password);
                assertFalse(password.isSaveEnabled());
                password.setText("demo recheck");
                label(host, R.string.bank_review).performClick();
            });
            chooseDialogAction("button2");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(3, requests.size());
            assertEquals(BANK, model.account.bank);
            reply(200, "{\"changed\":true}");
            scenario.onActivity(host -> label(host, R.string.bank_review).performClick());
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertNotNull(label(host, R.string.bank_saved));
                checkProfile(host, "12345678");
                assertNotNull(find(host.findViewById(R.id.panel), OTHER_BANK));
                assertNull(host.findViewById(R.string.password));
                assertEquals(4, requests.size());
            });
        });
    }

    @Test public void switchReportsLoadHundredAndContinueWithoutDuplicates() throws Exception {
        withProfile((scenario, model) -> {
            reply(200, REPORT);
            scenario.onActivity(host -> host.select(LensModel.Tab.REPORTS));
            waitForWorker(model);
            reply(200, MONTH);
            scenario.onActivity(host -> {
                assertTrue(label(host, R.string.quarterly).isSelected());
                label(host, R.string.monthly).performClick();
            });
            waitForWorker(model);
            for (int page = 0; page < 20; ++page) reply(200, dailyPage(1 + 5 * page, 5));
            scenario.onActivity(host -> {
                assertNotNull(find(host.findViewById(R.id.panel), "14.51 MKD"));
                assertNull(label(host, R.string.remaining));
                assertNull(label(host, R.string.no_limit));
                label(host, R.string.daily).performClick();
            });
            waitForWorker(model);
            assertEquals(25, requests.size());
            assertEquals(DailyReport.today(), body(5).getString("report_date"));
            assertEquals(95, body(24).getInt("last_id"));
            reply(200, dailyPage(101, 3));
            reply(200, dailyPage(0, 0));
            scenario.onActivity(host -> {
                assertEquals(100, model.daily.rows.size());
                assertNotNull(find(host.findViewById(R.id.panel), "100. Demo shop 100"));
                assertNotNull(find(host.findViewById(R.id.panel), "-31.50 MKD"));
                label(host, R.string.show_more).performClick();
            });
            waitForWorker(model);
            assertEquals(100, body(25).getInt("last_id"));
            assertEquals("cursor-100", body(25).getString("last_date"));
            scenario.onActivity(host -> {
                assertEquals(103, model.daily.rows.size());
                assertNull(label(host, R.string.show_more));
                label(host, R.string.quarterly).performClick();
                assertNotNull(find(host.findViewById(R.id.panel), "1320 MKD"));
                label(host, R.string.daily).performClick();
                assertNotNull(find(host.findViewById(R.id.panel), "103. Demo shop 103"));
                assertEquals(27, requests.size());
            });
            reply(200, "{\"pin_logout\":true}");
            scenario.onActivity(host -> {
                host.select(LensModel.Tab.PROFILE);
                label(host, R.string.logout).performClick();
            });
            waitForWorker(model);
            assertNull(model.account);
            assertNull(model.report);
            assertNull(model.monthly);
            assertNull(model.daily);
            assertNull(vault.read());
        });
    }

    @Test public void dailyFailureKeepsRowsAndChangingDateClearsCursor() throws Exception {
        withProfile((scenario, model) -> {
            reply(200, dailyPage(1, 5));
            reply(503, "{}");
            scenario.onActivity(host -> {
                model.chooseRange(LensModel.Range.DAILY);
                host.select(LensModel.Tab.REPORTS);
            });
            waitForWorker(model);
            reply(200, dailyPage(6, 1));
            reply(200, dailyPage(1, 0));
            scenario.onActivity(host -> {
                assertEquals(5, model.daily.rows.size());
                assertNotNull(label(host, R.string.service_error));
                label(host, R.string.retry_action).performClick();
            });
            waitForWorker(model);
            assertEquals(5, body(5).getInt("last_id"));
            assertEquals(6, model.daily.rows.size());
            reply(200, dailyPage(1, 0));
            scenario.onActivity(host -> model.loadDay("2024-02-29"));
            waitForWorker(model);
            assertTrue(body(7).isNull("last_id"));
            assertEquals("2024-02-29", body(7).getString("report_date"));
            scenario.onActivity(host -> {
                assertNotNull(label(host, R.string.no_day));
                assertTrue(model.daily.rows.isEmpty());
                assertNull(label(host, R.string.show_more));
            });
        });
    }

    private static Irregularity exampleIncident(byte[] photo) {
        return new Irregularity(" Demo shop ", " Test Street 10 ", " Немаше сметка. ", photo);
    }

    private static byte[] examplePhoto() {
        Bitmap pixels = Bitmap.createBitmap(1800, 900, Bitmap.Config.ARGB_8888);
        pixels.eraseColor(0xff1177cc);
        try {
            return ReportCamera.encode(pixels, 90);
        } finally {
            pixels.recycle();
        }
    }

    @Test public void incidentRequiresLoginAndAllThreeFieldsButNoPhoto() throws Exception {
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> client().reportIrregularity(exampleIncident(null))).reason);
        assertTrue(requests.isEmpty());
        UjpClient api = signedIn();
        assertEquals(R.string.incident_subject, Irregularity.EMPTY.invalidField());
        assertEquals(R.string.incident_location, new Irregularity("A", "   ", "C", null).invalidField());
        assertEquals(R.string.incident_description, new Irregularity("A", "B", "\n", null).invalidField());
        String longText = new String(new char[301]).replace('\0', 'A');
        assertEquals(R.string.incident_required, assertThrows(UjpClient.Issue.class,
                () -> api.reportIrregularity(new Irregularity("A", "B", longText, null))).reason);
        assertEquals(2, requests.size());
        reply(200, "{\"sent\":\"ok\"}");
        api.reportIrregularity(exampleIncident(null));
        assertEquals(3, requests.size());
        assertEquals("POST", requests.get(2).method());
        assertEquals("/api/report_irregularity", requests.get(2).url().encodedPath());
        assertEquals("test=phase-two", requests.get(2).header("Cookie"));
        assertTrue(requests.get(2).body().isOneShot());
        JSONObject data = body(2);
        assertEquals(4, data.length());
        assertEquals(EMAIL, data.getString("username"));
        assertEquals("Demo shop", data.getString("subject"));
        assertEquals("Test Street 10", data.getString("location"));
        assertEquals("Немаше сметка.", data.getString("description"));
        assertFalse(data.has("image"));
        assertFalse(vault.read().toString().contains("Demo shop"));
    }

    @Test public void incidentPhotoIsOrientedJpegAndSentAsOneDataUrl() throws Exception {
        UjpClient api = signedIn();
        byte[] jpeg = examplePhoto();
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length, bounds);
        assertEquals("image/jpeg", bounds.outMimeType);
        assertEquals(800, bounds.outWidth);
        assertEquals(1600, bounds.outHeight);
        reply(200, "{\"sent\":true}");
        api.reportIrregularity(exampleIncident(jpeg));
        assertEquals(5, body(2).length());
        assertEquals("data:image/jpeg;base64," + android.util.Base64.encodeToString(jpeg,
                android.util.Base64.NO_WRAP), body(2).getString("image"));
        assertFalse(vault.read().has("image"));
    }

    @Test public void incidentErrorsAndLostResponsesNeverRetry() throws Exception {
        UjpClient api = signedIn();
        Irregularity draft = exampleIncident(null);
        reply(422, "{\"err_code\":\"E1005\"}");
        assertEquals(R.string.incident_rejected, assertThrows(UjpClient.Issue.class,
                () -> api.reportIrregularity(draft)).reason);
        reply(200, "{\"sent\":false}");
        assertEquals(R.string.incident_rejected, assertThrows(UjpClient.Issue.class,
                () -> api.reportIrregularity(draft)).reason);
        reply(413, "");
        assertEquals(R.string.incident_too_large, assertThrows(UjpClient.Issue.class,
                () -> api.reportIrregularity(draft)).reason);
        reply(200, "<html>Unexpected</html>");
        reply(503, "{}");
        for (int i = 0; i < 3; ++i)
            assertEquals(R.string.incident_unknown, assertThrows(UjpClient.Issue.class,
                    () -> api.reportIrregularity(draft)).reason);
        assertEquals(8, requests.size());
        reply(401, "{\"err_code\":\"E0004\"}");
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> api.reportIrregularity(draft)).reason);
        assertNull(vault.read());
    }

    @Test public void hornReturnsToFormAfterLoginAndClearsItOnExpiry() throws Exception {
        withActivity((scenario, model) -> {
            loginResponses();
            scenario.onActivity(host -> {
                host.findViewById(R.id.report_irregularity).performClick();
                assertNotNull(label(host, R.string.incident_login));
                assertNull(label(host, R.string.incident_review));
                assertTrue(requests.isEmpty());
                label(host, R.string.login).performClick();
                host.<EditText>findViewById(R.string.identity).setText(EMAIL);
                host.<EditText>findViewById(R.string.password).setText("fake password");
                label(host, R.string.continue_login).performClick();
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                host.<EditText>findViewById(R.string.pin).setText("0123");
                label(host, R.string.login).performClick();
            });
            waitForWorker(model);
            reply(401, "{\"err_code\":\"E0004\"}");
            scenario.onActivity(host -> {
                assertEquals(LensModel.Tab.IRREGULARITY, model.tab);
                assertNotNull(label(host, R.string.incident_review));
                assertEquals(2, requests.size());
                model.draft = exampleIncident(examplePhoto());
                model.sendIncident(model.draft);
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertNull(model.account);
                assertSame(Irregularity.EMPTY, model.draft);
                assertNotNull(label(host, R.string.expired));
                assertNull(label(host, R.string.incident_review));
            });
            assertNull(vault.read());
        });
    }

    @Test public void hornFormCountsValidatesReviewsAndReturnsToReceipt() throws Exception {
        withProfile((scenario, model) -> {
            BarcodeContent receipt = new BarcodeContent("Synthetic".getBytes(), false, false);
            scenario.onActivity(host -> {
                model.scan = receipt;
                host.findViewById(R.id.report_irregularity).performClick();
                assertEquals(LensModel.Tab.IRREGULARITY, model.tab);
                EditText subject = host.findViewById(R.string.incident_subject);
                EditText location = host.findViewById(R.string.incident_location);
                EditText description = host.findViewById(R.string.incident_description);
                assertFalse(description.isSaveEnabled());
                label(host, R.string.incident_review).performClick();
                assertNotNull(subject.getError());
                subject.setText("Demo shop");
                location.setText("Test Street 10");
                description.setText(new String(new char[320]).replace('\0', 'a'));
                assertEquals(300, description.length());
                assertNotNull(find(host.findViewById(R.id.panel), "300 / 300"));
                description.setText("Demo description");
                host.select(LensModel.Tab.CONFIG);
                host.findViewById(R.id.report_irregularity).performClick();
                assertEquals("Demo description", host.<EditText>findViewById(R.string.incident_description)
                        .getText().toString());
                label(host, R.string.incident_review).performClick();
            });
            chooseDialogAction("button2");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(3, requests.size());
            reply(200, "{\"sent\":\"ok\"}");
            scenario.onActivity(host -> label(host, R.string.incident_review).performClick());
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertEquals(4, requests.size());
                assertSame(Irregularity.EMPTY, model.draft);
                assertNotNull(label(host, R.string.incident_sent));
                label(host, R.string.incident_done).performClick();
                assertEquals(LensModel.Tab.CONFIG, model.tab);
                host.select(LensModel.Tab.SCAN);
                assertSame(receipt, model.scan);
            });
        });
    }

    @Test public void incidentPhotoSurvivesRotationAndCanBeRemovedOrDiscarded() throws Exception {
        withProfile((scenario, model) -> {
            byte[] bytes = examplePhoto();
            scenario.onActivity(host -> {
                model.draft = exampleIncident(bytes);
                host.select(LensModel.Tab.IRREGULARITY);
            });
            scenario.recreate();
            scenario.onActivity(host -> {
                assertSame(bytes, model.draft.photo);
                assertNotNull(label(host, R.string.incident_retake));
                label(host, R.string.incident_remove).performClick();
                assertNull(model.draft.photo);
                assertEquals("Demo shop", model.draft.subject.trim());
                label(host, R.string.incident_cancel).performClick();
            });
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertSame(Irregularity.EMPTY, model.draft);
            assertEquals(3, requests.size());
        });
    }

    @Test public void incidentRejectionPreservesDraftAndUnconfirmedCannotResend() throws Exception {
        withProfile((scenario, model) -> {
            Irregularity original = exampleIncident(examplePhoto());
            reply(422, "{\"err_code\":\"E1005\"}");
            scenario.onActivity(host -> {
                host.select(LensModel.Tab.IRREGULARITY);
                model.draft = original;
                model.sendIncident(exampleIncident(null));
                assertNull(model.busy);
                model.sendIncident(original);
                model.sendIncident(original);
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertEquals(4, requests.size());
                assertSame(original, model.draft);
                assertEquals(R.string.incident_rejected, model.incidentMessage);
                assertNotNull(label(host, R.string.incident_review));
                model.sendIncident(original);
            });
            waitForWorker(model);
            reply(200, "{\"pin_logout\":true}");
            scenario.onActivity(host -> {
                assertEquals(5, requests.size());
                assertNotNull(label(host, R.string.incident_unknown));
                assertNull(label(host, R.string.incident_review));
                model.sendIncident(original);
                assertNull(model.busy);
                host.select(LensModel.Tab.PROFILE);
                label(host, R.string.logout).performClick();
            });
            waitForWorker(model);
            assertSame(Irregularity.EMPTY, model.draft);
            assertNull(vault.read());
        });
    }

    @Test public void pinChangeNeedsAccountPasswordAndFourDigits() throws Exception {
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> client().changePin("example secret", "0012")).reason);
        assertTrue(requests.isEmpty());
        UjpClient api = signedIn();
        for (String pin : new String[]{"", "123", "12345", "12a4", " 123"}) {
            assertEquals(R.string.enter_pin, assertThrows(UjpClient.Issue.class,
                    () -> api.changePin("example secret", pin)).reason);
        }
        assertEquals(R.string.pin_password, assertThrows(UjpClient.Issue.class,
                () -> api.changePin("   ", "0012")).reason);
        assertEquals(2, requests.size());
        assertTrue(api.isSaved());
        reply(401, "{\"err_code\":\"E0012\"}");
        assertEquals(R.string.pin_password, assertThrows(UjpClient.Issue.class,
                () -> api.changePin("wrong", "0012")).reason);
        reply(200, "{\"changed_pin\":false}");
        assertEquals(R.string.pin_rejected, assertThrows(UjpClient.Issue.class,
                () -> api.changePin("example secret", "0012")).reason);
        assertNotNull(vault.read());
        reply(401, "{\"err_code\":\"E0004\"}");
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> api.changePin("example secret", "0012")).reason);
        assertNull(vault.read());
    }

    @Test public void pinChangeDropsOldSessionAndRequiresFreshPinLogin() throws Exception {
        UjpClient api = signedInWithBank();
        reply(200, "{\"changed_pin\":true,\"epdd_id\":12345678}")
                .header("Set-Cookie", "test=rotated; Secure; Path=/");
        UjpClient.Profile pending = api.changePin("example secret", "0012");
        assertEquals(EMAIL, pending.email);
        assertNull(pending.bank);
        assertFalse(api.isSaved());
        assertNull(vault.read());
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> api.quarter(8100)).reason);
        assertEquals(3, requests.size());
        assertEquals("POST", requests.get(2).method());
        assertEquals("/api/changepin", requests.get(2).url().encodedPath());
        assertEquals("test=phase-two", requests.get(2).header("Cookie"));
        assertTrue(requests.get(2).body().isOneShot());
        assertEquals(3, body(2).length());
        assertEquals(EMAIL, body(2).getString("username"));
        assertEquals("example secret", body(2).getString("password"));
        assertEquals("0012", body(2).get("pin"));
        reply(200, "{\"pin_authenticated\":true}")
                .header("Set-Cookie", "test=fresh; Secure; Path=/");
        assertEquals("Demo", api.verifyPin("0012").name);
        assertNull(requests.get(3).header("Cookie"));
        assertEquals(12345678, body(3).getInt("epdd_id"));
        assertFalse(vault.read().has("password"));
        assertFalse(vault.read().has("pin"));
        assertFalse(vault.read().toString().contains("example secret"));
        assertTrue(vault.read().toString().contains("test=fresh"));
        assertFalse(vault.read().toString().contains("test=rotated"));
    }

    @Test public void pinChangeUnknownOrInterruptedIsNotRetried() throws Exception {
        for (String response : new String[]{"{}", "{\"changed_pin\":true,\"epdd_id\":999}", null}) {
            requests.clear();
            UjpClient api = signedInWithBank();
            if (response != null) reply(200, response);
            assertEquals(R.string.pin_unknown, assertThrows(UjpClient.Issue.class,
                    () -> api.changePin("example secret", "0012")).reason);
            assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                    () -> api.verifyPin("0012")).reason);
            assertEquals(3, requests.size());
            assertNull(vault.read());
        }
    }

    @Test public void pinChangeWithLegacySessionWithoutIdRequiresFullLogin() throws Exception {
        signedIn();
        JSONObject saved = vault.read();
        saved.remove("epdd_id");
        vault.save(saved);
        UjpClient api = client();
        reply(200, "{\"authenticated\":true}");
        assertEquals(0, api.restore().userId);
        reply(200, "{\"changed_pin\":true}");
        assertNull(api.changePin("example secret", "4321"));
        assertNull(vault.read());
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class,
                () -> api.verifyPin("4321")).reason);
    }

    private static void fillPinChange(MainActivity host, String newPin) {
        host.<EditText>findViewById(R.string.password).setText("example secret");
        host.<EditText>findViewById(R.string.new_pin).setText(newPin);
        host.<EditText>findViewById(R.string.repeat_pin).setText(newPin);
        label(host, R.string.change_pin_save).performClick();
    }

    @Test public void pinScreenValidatesThenChangesAndReauthenticates() throws Exception {
        withActivity((scenario, model) -> {
            reply(200, "{\"epdd_authenticated\":true,\"epdd_id\":42,\"has_pin\":true}")
                    .header("Set-Cookie", "test=phase-one; Path=/; Secure");
            scenario.onActivity(host -> {
                host.select(LensModel.Tab.PROFILE);
                assertNull(label(host, R.string.change_pin));
                assertTrue(host.<EditText>findViewById(R.string.password).getTransformationMethod()
                        instanceof PasswordTransformationMethod);
                model.login(EMAIL, "fake password");
            });
            waitForWorker(model);
            scenario.onActivity(host -> {
                label(host, R.string.change_pin).performClick();
                EditText password = host.findViewById(R.string.password);
                EditText next = host.findViewById(R.string.new_pin);
                EditText repeat = host.findViewById(R.string.repeat_pin);
                assertTrue(password.getTransformationMethod() instanceof PasswordTransformationMethod);
                assertTrue(next.getTransformationMethod() instanceof PasswordTransformationMethod);
                assertTrue(repeat.getTransformationMethod() instanceof PasswordTransformationMethod);
                assertFalse(password.isSaveEnabled());
                assertFalse(next.isSaveEnabled());
                assertFalse(repeat.isSaveEnabled());
                assertNull(host.findViewById(R.string.pin));
                label(host, R.string.change_pin_save).performClick();
                assertNotNull(password.getError());
                password.setText("example secret");
                next.setText("89");
                label(host, R.string.change_pin_save).performClick();
                assertNotNull(next.getError());
                next.setText("8901");
                repeat.setText("8902");
                label(host, R.string.change_pin_save).performClick();
                assertNotNull(repeat.getError());
                label(host, R.string.cancel).performClick();
                assertNotNull(host.findViewById(R.string.pin));
                label(host, R.string.change_pin).performClick();
                assertEquals(0, host.<EditText>findViewById(R.string.new_pin).length());
                fillPinChange(host, "8901");
            });
            chooseDialogAction("button2");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            assertEquals(1, requests.size());
            reply(200, "{\"changed_pin\":true}");
            scenario.onActivity(host -> label(host, R.string.change_pin_save).performClick());
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            waitForWorker(model);
            assertEquals(2, requests.size());
            assertEquals("test=phase-one", requests.get(1).header("Cookie"));
            assertEquals("/api/changepin", requests.get(1).url().encodedPath());
            assertEquals(EMAIL, body(1).get("username"));
            assertNull(vault.read());
            reply(200, "{\"pin_authenticated\":true}").header("Set-Cookie", "test=new; Secure; Path=/");
            scenario.onActivity(host -> {
                assertNull(model.account);
                assertNotNull(label(host, R.string.pin_changed));
                assertNull(host.findViewById(R.string.password));
                EditText pin = host.findViewById(R.string.pin);
                assertTrue(pin.getTransformationMethod() instanceof PasswordTransformationMethod);
                assertEquals(0, pin.length());
                pin.setText("8901");
                label(host, R.string.login).performClick();
            });
            waitForWorker(model);
            assertEquals(42, body(2).getInt("epdd_id"));
            assertEquals(42, model.account.userId);
            assertTrue(model.saved);
        });
    }

    @Test public void profilePinChangeCanCancelRejectAndConfirm() throws Exception {
        withProfile((scenario, model) -> {
            UjpClient.Profile original = model.account;
            BarcodeContent scan = new BarcodeContent("Demo".getBytes(), false, false);
            reply(422, "{\"err_code\":\"E0022\"}");
            scenario.onActivity(host -> {
                model.scan = scan;
                host.select(LensModel.Tab.PROFILE);
                label(host, R.string.change_pin).performClick();
                host.getOnBackPressedDispatcher().onBackPressed();
                checkProfile(host, "12345678");
                label(host, R.string.change_pin).performClick();
                fillPinChange(host, "4321");
            });
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            waitForWorker(model);
            assertSame(original, model.account);
            assertNotNull(vault.read());
            reply(200, "{\"changed_pin\":true}");
            scenario.onActivity(host -> {
                assertEquals(R.string.pin_password, model.profileMessage);
                assertEquals(0, host.<EditText>findViewById(R.string.password).length());
                assertEquals(0, host.<EditText>findViewById(R.string.repeat_pin).length());
                fillPinChange(host, "4321");
            });
            chooseDialogAction("button1");
            InstrumentationRegistry.getInstrumentation().waitForIdleSync();
            waitForWorker(model);
            scenario.onActivity(host -> {
                assertNull(model.account);
                assertFalse(model.saved);
                assertNotNull(model.pending);
                assertNotNull(label(host, R.string.pin_changed));
                assertNull(label(host, R.string.bank_edit));
                assertSame(scan, model.scan);
                model.changePin(original, "example secret", "4321");
                assertNull(model.busy);
            });
            assertEquals(5, requests.size());
            assertNull(vault.read());
        });
    }

    @Test public void expiredAndInvalidLogin() throws Exception {
        UjpClient api = signedIn();
        reply(401, "{\"err_code\":\"E0004\"}");
        assertEquals(R.string.expired, assertThrows(UjpClient.Issue.class, () -> api.quarter(8100)).reason);
        assertNull(vault.read());
        reply(422, "{\"err_code\":\"E0012\"}");
        assertEquals(R.string.invalid_login, assertThrows(UjpClient.Issue.class,
                () -> api.login(EMAIL, "wrong")).reason);
        assertNull(vault.read());
    }
}
