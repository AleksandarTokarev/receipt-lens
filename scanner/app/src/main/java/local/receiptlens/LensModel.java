package local.receiptlens;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import androidx.lifecycle.AndroidViewModel;
import androidx.lifecycle.MutableLiveData;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import okhttp3.OkHttpClient;

/** The main thread owns UI state. A single worker owns the HTTP client and cookie jar. */
public final class LensModel extends AndroidViewModel {
    enum Tab { SCAN, REPORTS, PROFILE, CONFIG, IRREGULARITY }
    enum Job { RESTORE, LOGIN, PIN, CHANGE_PIN, LOGOUT, REPORT, SUBMIT, BANK, IRREGULARITY }
    enum Range { DAILY, MONTHLY, QUARTERLY }
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final UjpClient client;
    private boolean closed;
    final MutableLiveData<Integer> changes = new MutableLiveData<>();
    Tab tab = Tab.SCAN;
    Tab beforeIncident = Tab.SCAN;
    boolean loginForIncident;
    Irregularity draft = Irregularity.EMPTY;
    int incidentMessage;
    String incidentCode = "";
    Job busy;
    UjpClient.Profile account, pending;
    boolean restoreFailed, saved;
    BarcodeContent scan;
    Range range = Range.QUARTERLY;
    QuarterReport report, monthly;
    DailyReport daily;
    int period = QuarterReport.current();
    int month = DailyReport.currentMonth();
    String day = DailyReport.today();
    int profileMessage, reportMessage, scanMessage;
    String registered, profileCode = "", reportCode = "", scanCode = "";

    public LensModel(Application app) {
        this(app, new UjpClient(new SessionVault(app), new OkHttpClient.Builder()));
    }

    LensModel(Application app, UjpClient client) {
        super(app);
        this.client = client;
        restore();
    }

    private interface Work<T> { T run() throws Exception; }

    private <T> void run(Job job, Work<T> work, Consumer<T> success) {
        run(job, true, work, success);
    }

    private <T> void run(Job job, boolean announce, Work<T> work, Consumer<T> success) {
        if (busy != null) return;
        Range requested = range;
        busy = job;
        if (announce) notifyUi();
        worker.execute(() -> {
            try {
                T result = work.run();
                boolean persistent = client.isSaved();
                main.post(() -> {
                    if (closed) return;
                    busy = null;
                    saved = persistent;
                    success.accept(result);
                    if (busy == null) notifyUi();
                });
            } catch (Exception ex) {
                boolean persistent = client.isSaved();
                UjpClient.Issue issue = ex instanceof UjpClient.Issue problem ? problem :
                        new UjpClient.Issue(job == Job.CHANGE_PIN ? R.string.pin_unknown :
                                job == Job.IRREGULARITY ? R.string.incident_unknown :
                                job == Job.BANK ? R.string.bank_unknown :
                                job == Job.SUBMIT ? R.string.unknown_submission : R.string.bad_response);
                main.post(() -> {
                    if (closed) return;
                    busy = null;
                    saved = persistent;
                    if (issue.reason == R.string.expired || issue.reason == R.string.pin_unknown || job == Job.LOGOUT) {
                        removeAccount();
                        if (job == Job.LOGOUT) clearScan();
                        profileMessage = issue.reason;
                        if (job == Job.SUBMIT) scanMessage = R.string.expired;
                    } else if (job == Job.IRREGULARITY) {
                        incidentMessage = issue.reason;
                        incidentCode = issue.code;
                    } else if (job == Job.REPORT) {
                        if (range == requested) {
                            reportMessage = issue.reason;
                            reportCode = issue.code;
                        }
                    } else if (job == Job.SUBMIT) {
                        scanMessage = issue.reason;
                        scanCode = issue.code;
                        clearReports();
                    } else {
                        if (job == Job.BANK && issue.reason == R.string.bank_unknown)
                            account = account.withBank(null);
                        if (job == Job.RESTORE) restoreFailed = true;
                        profileMessage = issue.reason;
                        profileCode = issue.code;
                    }
                    notifyUi();
                });
            }
        });
    }

    private void notifyUi() { changes.setValue(0); }

    void restore() {
        if (busy != null) return;
        profileMessage = 0;
        restoreFailed = false;
        run(Job.RESTORE, client::restore, restored -> account = restored);
    }

    void login(String username, String password) {
        if (busy != null || account != null) return;
        profileMessage = 0;
        run(Job.LOGIN, () -> client.login(username, password), profile -> pending = profile);
    }

    void verifyPin(String pin) {
        if (busy != null || pending == null) return;
        profileMessage = 0;
        run(Job.PIN, () -> client.verifyPin(pin), profile -> {
            account = profile;
            pending = null;
            profileCode = "";
            if (loginForIncident && tab == Tab.PROFILE) tab = Tab.IRREGULARITY;
            loginForIncident = false;
            if (scanMessage == R.string.expired) scanMessage = 0;
        });
    }

    UjpClient.Profile pinOwner() { return account != null ? account : pending; }

    void changePin(UjpClient.Profile owner, String password, String newPin) {
        if (busy != null || tab != Tab.PROFILE || owner == null || owner != pinOwner()) return;
        profileMessage = 0;
        profileCode = "";
        boolean returnToIncident = loginForIncident;
        run(Job.CHANGE_PIN, () -> client.changePin(password, newPin), next -> {
            removeAccount();
            loginForIncident = returnToIncident;
            pending = next;
            profileMessage = next == null ? R.string.pin_changed_login : R.string.pin_changed;
        });
    }

    void cancelPin() {
        if (busy != null) return;
        worker.execute(client::forget);
        removeAccount();
        notifyUi();
    }

    void clearIncident() {
        draft = Irregularity.EMPTY;
        incidentMessage = 0;
        incidentCode = "";
    }

    void sendIncident(Irregularity reviewed) {
        if (tab != Tab.IRREGULARITY || account == null || busy != null || draft != reviewed
                || reviewed.invalidField() != 0 || incidentMessage == R.string.incident_unknown) return;
        incidentMessage = 0;
        incidentCode = "";
        run(Job.IRREGULARITY, () -> { client.reportIrregularity(reviewed); return true; }, ok -> {
            clearIncident();
            incidentMessage = R.string.incident_sent;
        });
    }

    void updateBank(String number, String password) {
        if (account == null || busy != null) return;
        profileMessage = 0;
        profileCode = "";
        run(Job.BANK, () -> client.updateBank(number, password), updated -> {
            account = updated;
            profileMessage = R.string.bank_saved;
        });
    }

    void logout() {
        if (busy != null) return;
        run(Job.LOGOUT, () -> { client.logout(); return true; }, ok -> {
            removeAccount();
            clearScan();
            profileMessage = R.string.logged_out;
        });
    }

    private void removeAccount() {
        saved = restoreFailed = false;
        pending = account = null;
        loginForIncident = false;
        clearIncident();
        clearReports();
        range = Range.QUARTERLY;
        period = QuarterReport.current();
        month = DailyReport.currentMonth();
        day = DailyReport.today();
        profileMessage = reportMessage = 0;
        profileCode = reportCode = "";
        if (registered != null) clearScan();
    }

    private void clearReports() {
        report = monthly = null;
        daily = null;
        reportMessage = 0;
        reportCode = "";
    }

    void chooseRange(Range next) {
        if (account == null || range == next || (busy != null && busy != Job.REPORT)) return;
        range = next;
        reportMessage = 0;
        notifyUi();
    }

    void ensureReport() {
        if (account == null || busy != null || reportMessage != 0) return;
        switch (range) {
            case QUARTERLY -> { if (report == null) loadReport(period); }
            case MONTHLY -> { if (monthly == null) loadMonth(month); }
            case DAILY -> { if (daily == null) loadDay(day); }
        }
    }

    void loadReport(int selected) {
        if (busy != null || account == null || selected < QuarterReport.FIRST
                || selected > QuarterReport.current()) return;
        period = selected;
        report = null;
        reportMessage = 0;
        run(Job.REPORT, () -> client.quarter(selected), result -> report = result);
    }

    void loadMonth(int selected) {
        if (busy != null || account == null || selected < QuarterReport.FIRST * 3
                || selected > DailyReport.currentMonth()) return;
        month = selected;
        monthly = null;
        reportMessage = 0;
        run(Job.REPORT, () -> client.monthly(selected), result -> monthly = result);
    }

    void loadDay(String selected) {
        if (busy != null || account == null || selected.compareTo(DailyReport.FIRST_DAY) < 0
                || selected.compareTo(DailyReport.today()) > 0) return;
        day = selected;
        daily = null;
        loadMore();
    }

    void loadMore() {
        if (busy != null || account == null || range != Range.DAILY || (daily != null && !daily.more)) return;
        reportMessage = 0;
        DailyReport list = daily == null ? new DailyReport() : daily;
        loadPage(list, list.rows.size() + DailyReport.BATCH, 0);
    }

    private void loadPage(DailyReport list, int target, int page) {
        String requestedDay = day;
        DailyReport.Receipt cursor = list.last();
        // Show the first page immediately. Avoid rebuilding the list on every small response.
        run(Job.REPORT, page <= 1 || page % 5 == 0, () -> client.daily(requestedDay, cursor), rows -> {
            list.append(rows, target);
            daily = list;
            if (tab == Tab.REPORTS && range == Range.DAILY && list.more
                    && list.rows.size() < target && page + 1 < DailyReport.MAX_PAGES)
                loadPage(list, target, page + 1);
        });
    }

    void clearScan() {
        scan = null;
        registered = null;
        scanMessage = 0;
        scanCode = "";
    }

    boolean canSubmit() {
        return account != null && scan != null && registered == null && busy == null
                && scanMessage != R.string.duplicate && scanMessage != R.string.unknown_submission;
    }

    void submit(int language) {
        if (!canSubmit()) return;
        BarcodeContent receipt = scan;
        scanMessage = 0;
        run(Job.SUBMIT, () -> client.submit(receipt, language), details -> {
            registered = details;
            clearReports();
        });
    }

    @Override protected void onCleared() {
        closed = true;
        worker.shutdown();
        clearIncident();
        clearScan();
    }
}
