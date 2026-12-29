package local.receiptlens;

import android.app.AlertDialog;
import android.app.DatePickerDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.DateFormatSymbols;
import java.util.Calendar;
import java.util.Locale;

import static local.receiptlens.LensModel.Job;
import static local.receiptlens.LensModel.Range;
import static local.receiptlens.LensModel.Tab;

final class AccountPanels {
    private static final int MINT = 0xff77f4d3, WHITE = 0xfff7fcfd, GRAY = 0xffb3c7cc, WARN = 0xffffbf92;
    private static final int MATCH = ViewGroup.LayoutParams.MATCH_PARENT, WRAP = ViewGroup.LayoutParams.WRAP_CONTENT;
    private final MainActivity host;
    private final LensModel model;
    private final LinearLayout panel;
    private final ScrollView page;
    private final AppLanguage language;
    private final View[] tabs;
    private boolean editingBank;
    private UjpClient.Profile pinEditor;
    private DailyReport displayedDay;

    AccountPanels(MainActivity host, LensModel model, AppLanguage language) {
        this.host = host;
        this.model = model;
        panel = host.findViewById(R.id.panel);
        page = host.findViewById(R.id.page);
        this.language = language;
        tabs = new View[]{host.findViewById(R.id.tab_scan), host.findViewById(R.id.tab_reports),
                host.findViewById(R.id.tab_profile), host.findViewById(R.id.tab_config),
                host.findViewById(R.id.report_irregularity)};
        for (Tab tab : Tab.values()) tabs[tab.ordinal()].setOnClickListener(v -> host.select(tab));
    }

    private int dp(int size) { return Math.round(host.getResources().getDisplayMetrics().density * size); }
    private String str(int res, Object... args) {
        return args.length == 0 ? host.getString(res) : host.getString(res, args);
    }

    private LinearLayout.LayoutParams block(int margin) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
        lp.topMargin = dp(margin);
        return lp;
    }

    private GradientDrawable fill(int color, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private TextView text(LinearLayout parent, String value, int size, int color, int top) {
        TextView view = new TextView(host);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setSaveEnabled(false);
        if (size >= 17) view.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        view.setLineSpacing(dp(2), 1);
        parent.addView(view, block(top));
        return view;
    }

    private void title(int label) { text(panel, str(label), 25, WHITE, 0); }
    private void hint(int label) { text(panel, str(label), 15, GRAY, 10); }
    private void notice(int id, String code) {
        if (id != 0) text(panel, str(id) + (code.isEmpty() ? "" : "  ·  " + code), 15,
                id == R.string.logged_out || id == R.string.bank_saved || id == R.string.pin_changed
                        || id == R.string.pin_changed_login ? MINT : WARN, 14)
                .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
    }

    private LinearLayout box() {
        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackground(fill(0xff14252d, 18));
        box.setPadding(dp(17), dp(14), dp(17), dp(16));
        panel.addView(box, block(16));
        return box;
    }

    private Button control(int label, boolean primary, Runnable onClick) {
        Button b = new Button(host);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setStateListAnimator(null);
        b.setMinHeight(dp(52));
        b.setBackgroundResource(R.drawable.control);
        b.setTextColor(host.getColorStateList(R.color.button_text));
        b.setSelected(primary);
        b.setEnabled(model.busy == null);
        b.setOnClickListener(v -> onClick.run());
        return b;
    }

    private Button button(int label, boolean primary, Runnable onClick) {
        Button b = control(label, primary, onClick);
        panel.addView(b, block(14));
        return b;
    }

    private EditText field(int label, int inputType) {
        text(panel, str(label), 14, GRAY, 18).setLabelFor(label);
        EditText field = new EditText(host);
        field.setId(label);
        // setSingleLine replaces the masking applied by password input types.
        if ((inputType & InputType.TYPE_TEXT_FLAG_MULTI_LINE) == 0) field.setSingleLine();
        field.setInputType(inputType);
        field.setSaveEnabled(false);
        if (android.os.Build.VERSION.SDK_INT >= 26)
            field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setTextColor(WHITE);
        field.setTextSize(17);
        field.setMinHeight(dp(52));
        field.setPadding(dp(16), dp(10), dp(16), dp(10));
        field.setBackground(fill(0xff1a3039, 12));
        panel.addView(field, block(6));
        return field;
    }

    void render() {
        boolean camera = model.tab == Tab.SCAN && model.scan == null;
        for (Tab tab : Tab.values()) {
            tabs[tab.ordinal()].setSelected(model.tab == tab);
            tabs[tab.ordinal()].setEnabled(model.busy != Job.LOGOUT && model.busy != Job.CHANGE_PIN);
        }
        TextView status = host.findViewById(R.id.session);
        status.setText(model.account != null ? R.string.connected :
                model.busy == Job.RESTORE ? R.string.session_busy : R.string.offline);
        host.findViewById(R.id.scan_page).setVisibility(camera ? View.VISIBLE : View.GONE);
        page.setVisibility(camera ? View.GONE : View.VISIBLE);
        if (host.getCurrentFocus() instanceof EditText)
            host.getSystemService(InputMethodManager.class).hideSoftInputFromWindow(panel.getWindowToken(), 0);
        if (model.tab != Tab.PROFILE || model.account == null || model.busy != null) editingBank = false;
        if (model.tab != Tab.PROFILE || pinEditor != model.pinOwner()) pinEditor = null;
        DailyReport nextDay = model.tab == Tab.REPORTS && model.range == Range.DAILY ? model.daily : null;
        if (nextDay == null || nextDay != displayedDay) page.scrollTo(0, 0);
        displayedDay = nextDay;
        panel.removeAllViews();
        if (camera) return;
        switch (model.tab) {
            case PROFILE -> profile();
            case REPORTS -> reports();
            case SCAN -> result();
            case CONFIG -> config();
            case IRREGULARITY -> irregularity();
        }
    }

    private void irregularity() {
        LinearLayout heading = new LinearLayout(host);
        heading.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(heading, block(0));
        text(heading, str(R.string.incident_title), 22, WHITE, 0)
                .setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1));
        Button info = control(R.string.incident_help_mark, false, () ->
                new AlertDialog.Builder(host).setTitle(R.string.incident_title)
                        .setMessage(R.string.incident_help).setPositiveButton(android.R.string.ok, null).show());
        info.setContentDescription(str(R.string.incident_help_label));
        info.setTextSize(19);
        info.setTextColor(MINT);
        info.setPadding(0, 0, 0, 0);
        heading.addView(info, dp(48), dp(48));

        if (model.busy != null) {
            hint(model.busy == Job.IRREGULARITY ? R.string.incident_sending : R.string.working);
            return;
        }
        if (model.account == null) {
            if (model.profileMessage == R.string.expired) notice(R.string.expired, "");
            hint(R.string.incident_login);
            button(R.string.login, true, () -> {
                model.loginForIncident = true;
                host.select(Tab.PROFILE);
            });
            return;
        }
        if (model.incidentMessage == R.string.incident_sent) {
            text(box(), str(R.string.incident_sent), 17, MINT, 0)
                    .setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            button(R.string.incident_done, true, () -> {
                model.clearIncident();
                host.select(model.beforeIncident);
            });
            button(R.string.incident_new, false, () -> { model.clearIncident(); render(); });
            return;
        }
        notice(model.incidentMessage, model.incidentCode);
        Irregularity draft = model.draft;
        if (model.incidentMessage == R.string.incident_unknown) {
            text(box(), incidentSummary(draft), 15, WHITE, 0);
            if (draft.photo != null) incidentPreview(draft.photo);
            button(R.string.incident_discard, false, this::discardIncident);
            return;
        }

        EditText subject = field(R.string.incident_subject, InputType.TYPE_CLASS_TEXT);
        EditText location = field(R.string.incident_location, InputType.TYPE_CLASS_TEXT);
        EditText description = field(R.string.incident_description, InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        subject.setHint(R.string.incident_subject_hint);
        location.setHint(R.string.incident_location_hint);
        description.setHint(R.string.incident_description_hint);
        subject.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        location.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        description.setGravity(Gravity.TOP | Gravity.START);
        description.setMinLines(3);
        description.setFilters(new InputFilter[]{new InputFilter.LengthFilter(Irregularity.LIMIT)});
        subject.setText(draft.subject);
        location.setText(draft.location);
        description.setText(draft.description);
        TextView count = text(panel, "", 13, GRAY, 4);
        count.setGravity(Gravity.END);
        count.setText(str(R.string.incident_count, description.length(), Irregularity.LIMIT));
        TextWatcher watch = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int length, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int length) {}
            @Override public void afterTextChanged(Editable s) {
                if (subject.getParent() != panel || model.tab != Tab.IRREGULARITY) return;
                model.draft = new Irregularity(subject.getText().toString(), location.getText().toString(),
                        description.getText().toString(), draft.photo);
                count.setText(str(R.string.incident_count, description.length(), Irregularity.LIMIT));
            }
        };
        subject.addTextChangedListener(watch);
        location.addTextChangedListener(watch);
        description.addTextChangedListener(watch);

        if (draft.photo == null) {
            Button take = button(R.string.incident_add_photo, false, host::takeReportPhoto);
            take.setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_report_camera, 0, 0, 0);
            take.setPaddingRelative(dp(20), 0, dp(20), 0);
        } else {
            incidentPreview(draft.photo);
            LinearLayout actions = new LinearLayout(host);
            panel.addView(actions, block(10));
            actions.addView(control(R.string.incident_retake, false, host::takeReportPhoto),
                    new LinearLayout.LayoutParams(0, WRAP, 1));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1);
            lp.setMarginStart(dp(8));
            actions.addView(control(R.string.incident_remove, false, () -> attachIncidentPhoto(null)), lp);
        }
        button(R.string.incident_review, true, this::reviewIncident);
        button(R.string.incident_cancel, false, this::discardIncident);
    }

    void attachIncidentPhoto(byte[] jpeg) {
        Irregularity updated = model.draft.withPhoto(jpeg);
        model.draft = updated;
        if (model.incidentMessage == R.string.incident_too_large) {
            model.incidentMessage = 0;
            model.incidentCode = "";
        }
        render();
        page.post(() -> {
            if (model.tab == Tab.IRREGULARITY && model.draft == updated)
                page.fullScroll(View.FOCUS_DOWN);
        });
    }

    private void incidentPreview(byte[] jpeg) {
        ImageView photo = new ImageView(host);
        photo.setContentDescription(str(R.string.incident_preview));
        photo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        photo.setBackground(fill(0xff14252d, 12));
        Bitmap image = BitmapFactory.decodeByteArray(jpeg, 0, jpeg.length);
        photo.setImageBitmap(image);
        photo.setOnClickListener(v -> {
            ImageView full = new ImageView(host);
            full.setAdjustViewBounds(true);
            full.setScaleType(ImageView.ScaleType.FIT_CENTER);
            full.setImageBitmap(image);
            new AlertDialog.Builder(host).setView(full).setPositiveButton(android.R.string.ok, null).show();
        });
        LinearLayout.LayoutParams lp = block(10);
        lp.height = dp(200);
        panel.addView(photo, lp);
    }

    private String incidentSummary(Irregularity draft) {
        return str(R.string.incident_summary, model.account.email, draft.subject.trim(), draft.location.trim(),
                draft.description.trim(), str(draft.photo == null ? R.string.incident_no_photo : R.string.incident_attached));
    }

    private void reviewIncident() {
        Irregularity reviewed = model.draft;
        int missing = reviewed.invalidField();
        if (missing != 0) {
            EditText field = panel.findViewById(missing);
            field.requestFocus();
            field.setError(str(R.string.incident_required));
            return;
        }
        UjpClient.Profile owner = model.account;
        new AlertDialog.Builder(host).setTitle(R.string.incident_confirm)
                .setMessage(incidentSummary(reviewed))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.incident_send, (dialog, which) -> {
                    if (model.account == owner) model.sendIncident(reviewed);
                }).show();
    }

    private void discardIncident() {
        Runnable close = () -> {
            model.clearIncident();
            host.select(model.beforeIncident);
        };
        if (model.draft.empty()) close.run();
        else new AlertDialog.Builder(host).setTitle(R.string.incident_discard_title)
                .setMessage(R.string.incident_discard_message)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.incident_discard, (dialog, which) -> close.run()).show();
    }

    private void config() {
        title(R.string.tab_config);
        LinearLayout card = box();
        text(card, str(R.string.app_language), 17, WHITE, 0);
        RadioGroup options = new RadioGroup(host);
        card.addView(options, block(8));
        for (AppLanguage choice : AppLanguage.values()) {
            RadioButton option = new RadioButton(host);
            option.setId(View.generateViewId());
            option.setSaveEnabled(false);
            option.setText(choice.label);
            option.setTextSize(17);
            option.setTextColor(choice == language ? MINT : WHITE);
            option.setMinHeight(dp(56));
            option.setPaddingRelative(dp(10), 0, 0, 0);
            options.addView(option, MATCH, WRAP);
            if (choice == language) options.check(option.getId());
            option.setOnClickListener(v -> host.chooseLanguage(choice));
        }
    }

    private void profileTitle(int label) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        panel.addView(row, block(0));
        text(row, str(label), 25, WHITE, 0).setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1));
        TextView version = text(row, str(R.string.app_version, BuildConfig.VERSION_NAME), 14, GRAY, 0);
        version.setLayoutParams(new LinearLayout.LayoutParams(WRAP, WRAP));
        version.setPaddingRelative(dp(8), 0, 0, 0);
    }

    private void profile() {
        if (model.busy != null) {
            profileTitle(R.string.tab_profile);
            hint(model.busy == Job.CHANGE_PIN ? R.string.pin_changing :
                    model.busy == Job.BANK ? R.string.bank_saving : R.string.working);
            return;
        }
        if (pinEditor != null) {
            pinForm(pinEditor);
            return;
        }
        if (model.account != null) {
            if (editingBank) {
                bankForm();
                return;
            }
            profileTitle(R.string.account_title);
            LinearLayout info = box();
            text(info, str(R.string.account_name), 14, GRAY, 0);
            if (!model.account.name.isEmpty()) text(info, model.account.name, 21, WHITE, 5);
            text(info, model.account.email, 16, MINT, 4);
            LinearLayout idRow = new LinearLayout(host);
            idRow.setGravity(Gravity.CENTER_VERTICAL);
            info.addView(idRow, block(14));
            text(idRow, str(R.string.user_id), 14, GRAY, 0)
                    .setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1));
            if (model.account.userId > 0) {
                TextView number = text(idRow, Long.toString(model.account.userId), 16, MINT, 0);
                number.setLayoutParams(new LinearLayout.LayoutParams(WRAP, WRAP));
                number.setPaddingRelative(dp(8), 0, 0, 0);
            } else {
                text(info, str(R.string.user_id_unavailable), 14, WHITE, 4);
            }
            info.addView(control(R.string.change_pin, false, this::openPinForm), block(12));
            hint(model.saved ? R.string.account_saved : R.string.account_memory);
            LinearLayout bank = box();
            String number = model.account.bank;
            text(bank, str(R.string.bank_number), 14, GRAY, 0);
            if (number == null) text(bank, str(R.string.bank_unavailable), 15, GRAY, 6);
            else if (number.isEmpty()) text(bank, str(R.string.bank_missing), 16, WHITE, 6);
            else text(bank, number, 20, MINT, 6).setTypeface(Typeface.MONOSPACE);
            bank.addView(control("".equals(number) ? R.string.bank_add : R.string.bank_edit, false, () -> {
                editingBank = true;
                render();
            }), block(12));
            notice(model.profileMessage, model.profileCode);
            if (model.scan != null) button(R.string.back_receipt, true, () -> host.select(Tab.SCAN));
            button(R.string.view_reports, model.scan == null, () -> host.select(Tab.REPORTS));
            button(R.string.logout, false, model::logout);
            return;
        }
        profileTitle(R.string.login_title);
        notice(model.profileMessage, model.profileCode);
        if (model.restoreFailed) {
            button(R.string.retry_action, true, model::restore);
            button(R.string.disconnect, false, model::logout);
        } else if (model.pending != null) {
            text(panel, model.pending.email, 16, MINT, 12);
            if (model.profileMessage != R.string.pin_changed) hint(R.string.enter_pin);
            EditText pin = pinField(R.string.pin);
            Button login = button(R.string.login, true, () -> {
                String code = pin.getText().toString();
                if (!code.matches("[0-9]{4}")) { pin.setError(str(R.string.enter_pin)); return; }
                pin.getText().clear();
                model.verifyPin(code);
            });
            submitOnDone(pin, login);
            button(R.string.change_pin, false, this::openPinForm);
            button(R.string.change_login, false, model::cancelPin);
        } else {
            hint(R.string.offline_info);
            EditText email = field(R.string.identity, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
            EditText password = field(R.string.password, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
            email.setImeOptions(EditorInfo.IME_ACTION_NEXT);
            Button login = button(R.string.continue_login, true, () -> {
                String name = email.getText().toString().trim();
                String secret = password.getText().toString();
                if (name.isEmpty() || secret.isEmpty()) {
                    (name.isEmpty() ? email : password).setError(str(R.string.invalid_login));
                    return;
                }
                password.getText().clear();
                model.login(name, secret);
            });
            submitOnDone(password, login);
            text(panel, str(R.string.login_disclosure), 14, GRAY, 18);
        }
    }

    private EditText pinField(int label) {
        EditText input = field(label, InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_VARIATION_PASSWORD);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(4)});
        return input;
    }

    private void openPinForm() {
        model.profileMessage = 0;
        model.profileCode = "";
        pinEditor = model.pinOwner();
        render();
    }

    boolean closePinForm() {
        if (pinEditor == null || model.busy != null) return false;
        pinEditor = null;
        model.profileMessage = 0;
        model.profileCode = "";
        render();
        return true;
    }

    private void pinForm(UjpClient.Profile owner) {
        profileTitle(R.string.change_pin);
        text(panel, owner.email, 16, MINT, 8);
        hint(R.string.pin_change_hint);
        notice(model.profileMessage, model.profileCode);
        EditText password = field(R.string.password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText next = pinField(R.string.new_pin);
        EditText repeat = pinField(R.string.repeat_pin);
        password.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        next.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        Button save = button(R.string.change_pin_save, true, () -> {
            if (password.getText().toString().trim().isEmpty()) {
                password.requestFocus();
                password.setError(str(R.string.pin_password));
                return;
            }
            String proposed = next.getText().toString();
            if (!proposed.matches("[0-9]{4}")) {
                next.requestFocus();
                next.setError(str(R.string.enter_pin));
                return;
            }
            if (!proposed.contentEquals(repeat.getText())) {
                repeat.requestFocus();
                repeat.setError(str(R.string.pin_mismatch));
                return;
            }
            String message = str(R.string.pin_confirm_text, owner.email);
            if (!model.draft.empty()) message += "\n\n" + str(R.string.pin_draft_warning);
            new AlertDialog.Builder(host).setTitle(R.string.pin_confirm_title)
                    .setMessage(message)
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.change_pin, (dialog, which) -> {
                        if (pinEditor != owner || model.pinOwner() != owner || model.busy != null
                                || !proposed.contentEquals(next.getText()) || !proposed.contentEquals(repeat.getText())) return;
                        String secret = password.getText().toString();
                        password.getText().clear();
                        next.getText().clear();
                        repeat.getText().clear();
                        model.changePin(owner, secret, proposed);
                    }).show();
        });
        submitOnDone(repeat, save);
        button(R.string.cancel, false, this::closePinForm);
    }

    private void bankForm() {
        UjpClient.Profile profile = model.account;
        profileTitle("".equals(profile.bank) ? R.string.bank_add : R.string.bank_edit);
        text(panel, profile.email, 16, MINT, 8);
        hint(R.string.bank_hint);
        EditText number = field(R.string.bank_number, InputType.TYPE_CLASS_NUMBER);
        number.setImeOptions(EditorInfo.IME_ACTION_NEXT);
        if (profile.bank != null) {
            number.setText(profile.bank);
            number.setSelectAllOnFocus(true);
        }
        EditText password = field(R.string.password,
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Button review = button(R.string.bank_review, true, () -> {
            String proposed = number.getText().toString().trim();
            if (!proposed.matches("[0-9]{15}")) { number.setError(str(R.string.bank_invalid)); return; }
            if (proposed.equals(profile.bank)) { number.setError(str(R.string.bank_same)); return; }
            if (password.getText().toString().trim().isEmpty()) {
                password.setError(str(R.string.bank_password));
                return;
            }
            new AlertDialog.Builder(host).setTitle(R.string.bank_confirm)
                    .setMessage(str(R.string.bank_confirm_text, profile.email, proposed))
                    .setNegativeButton(R.string.cancel, null)
                    .setPositiveButton(R.string.bank_save, (dialog, which) -> {
                        if (!editingBank || model.account != profile || model.busy != null) return;
                        String secret = password.getText().toString();
                        password.getText().clear();
                        editingBank = false;
                        model.updateBank(proposed, secret);
                    }).show();
        });
        submitOnDone(password, review);
        button(R.string.cancel, false, () -> {
            password.getText().clear();
            editingBank = false;
            render();
        });
    }

    private void submitOnDone(EditText field, Button button) {
        field.setImeOptions(EditorInfo.IME_ACTION_DONE);
        field.setOnEditorActionListener((v, id, event) -> {
            if (id != EditorInfo.IME_ACTION_DONE) return false;
            button.performClick();
            return true;
        });
    }

    private void result() {
        BarcodeContent scan = model.scan;
        title(scan.corrected ? R.string.corrected : R.string.success);
        text(panel, str(scan.live ? R.string.live_info : R.string.photo_info, scan.length), 16, MINT, 5);
        LinearLayout content = box();
        text(content, str(scan.text == null ? R.string.barcode_binary : R.string.barcode_msg), 14, GRAY, 0);
        TextView value = text(content, scan.text == null ? scan.base64 : scan.text, 15, WHITE, 9);
        value.setTypeface(Typeface.MONOSPACE);
        value.setTextIsSelectable(true);
        if (scan.text == null) text(content, str(R.string.binary_help), 13, GRAY, 10);
        if (model.busy == Job.SUBMIT) {
            hint(R.string.submitting);
            return;
        }
        if (model.registered != null) {
            text(panel, str(R.string.registered), 18, MINT, 16);
            text(panel, model.registered, 16, WHITE, 6);
            button(R.string.view_reports, true, () -> host.select(Tab.REPORTS));
        } else {
            if (model.scanMessage == 0) hint(R.string.not_sent);
            else notice(model.scanMessage, model.scanCode);
            if (model.account == null)
                button(R.string.go_login, false, () -> host.select(Tab.PROFILE));
            else if (model.canSubmit()) button(R.string.submit, true, () -> confirm(scan));
            else if (model.busy == null) button(R.string.view_reports, true, () -> host.select(Tab.REPORTS));
            else hint(R.string.working);
        }
        button(R.string.again, model.account == null, host::rescan).setEnabled(model.busy != Job.LOGOUT);
        button(R.string.photo, false, host::anotherPhoto).setEnabled(model.busy != Job.LOGOUT);
    }

    private void confirm(BarcodeContent receipt) {
        UjpClient.Profile account = model.account;
        if (account == null) return;
        new AlertDialog.Builder(host).setTitle(R.string.submit_title)
                .setMessage(str(R.string.confirm_text, account.email))
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.submit, (dialog, which) -> {
                    if (receipt == model.scan && account == model.account)
                        model.submit(language.apiCode);
                }).show();
    }

    private String periodLabel(int period) {
        int q = period % 4;
        String[] months = new DateFormatSymbols(language.locale).getShortMonths();
        return str(R.string.quarter, period / 4, q + 1, months[q * 3], months[q * 3 + 2]);
    }

    private void chooseQuarter() {
        int current = QuarterReport.current();
        String[] labels = new String[current - QuarterReport.FIRST + 1];
        for (int i = 0; i < labels.length; ++i) labels[i] = periodLabel(current - i);
        new AlertDialog.Builder(host).setTitle(R.string.choose_period)
                .setSingleChoiceItems(labels, current - model.period, (dialog, index) -> {
                    dialog.dismiss();
                    model.loadReport(current - index);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private String monthLabel(int month) {
        String name = new DateFormatSymbols(language.locale).getMonths()[month % 12];
        return name + " " + month / 12;
    }

    private void chooseMonth() {
        int current = DailyReport.currentMonth();
        String[] labels = new String[current - QuarterReport.FIRST * 3 + 1];
        for (int i = 0; i < labels.length; ++i) labels[i] = monthLabel(current - i);
        new AlertDialog.Builder(host).setTitle(R.string.choose_month)
                .setSingleChoiceItems(labels, current - model.month, (dialog, index) -> {
                    dialog.dismiss();
                    model.loadMonth(current - index);
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private static Calendar pickerDate(String iso) {
        // Android's date picker interprets min/max in the device zone. Use
        // the Skopje calendar day as a date, independent of the phone's zone.
        Calendar date = Calendar.getInstance(Locale.ROOT);
        date.clear();
        date.set(Integer.parseInt(iso.substring(0, 4)), Integer.parseInt(iso.substring(5, 7)) - 1,
                Integer.parseInt(iso.substring(8, 10)), 12, 0);
        return date;
    }

    private void chooseDay() {
        Calendar selected = pickerDate(model.day);
        DatePickerDialog dialog = new DatePickerDialog(host,
                (view, year, month, day) -> model.loadDay(
                        String.format(Locale.ROOT, "%04d-%02d-%02d", year, month + 1, day)),
                selected.get(Calendar.YEAR), selected.get(Calendar.MONTH), selected.get(Calendar.DAY_OF_MONTH));
        dialog.getDatePicker().setMinDate(pickerDate(DailyReport.FIRST_DAY).getTimeInMillis());
        dialog.getDatePicker().setMaxDate(pickerDate(DailyReport.today()).getTimeInMillis());
        dialog.show();
    }

    private void rangeButton(LinearLayout row, Range range, int label) {
        Button b = control(label, model.range == range, () -> model.chooseRange(range));
        b.setEnabled(model.busy == null || model.busy == Job.REPORT);
        b.setTextSize(13);
        b.setPadding(dp(2), dp(6), dp(2), dp(6));
        b.setMinWidth(0);
        b.setMinHeight(dp(48));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(5));
        row.addView(b, lp);
    }

    private void reports() {
        title(R.string.tab_reports);
        if (model.account == null) {
            hint(R.string.report_info);
            button(R.string.login, true, () -> host.select(Tab.PROFILE));
            return;
        }
        LinearLayout row = new LinearLayout(host);
        panel.addView(row, block(14));
        rangeButton(row, Range.DAILY, R.string.daily);
        rangeButton(row, Range.MONTHLY, R.string.monthly);
        rangeButton(row, Range.QUARTERLY, R.string.quarterly);
        if (model.range == Range.DAILY) {
            dailyReport();
        } else {
            totalsReport(model.range == Range.QUARTERLY);
        }
        text(panel, str(R.string.source), 13, GRAY, 12).setGravity(Gravity.CENTER);
    }

    private void dailyReport() {
        hint(R.string.scan_date);
        Button choose = button(R.string.scan_date, false, this::chooseDay);
        choose.setText(str(R.string.quarter_selector, DailyReport.displayDate(model.day)));
        DailyReport day = model.daily;
        if (day != null && !day.rows.isEmpty()) {
            LinearLayout card = box();
            text(card, str(R.string.daily_count, day.rows.size()), 14, GRAY, 0);
            int index = 0;
            for (DailyReport.Receipt receipt : day.rows) {
                View divider = new View(host);
                divider.setBackgroundColor(0xff2b424b);
                LinearLayout.LayoutParams line = block(12);
                line.height = dp(1);
                card.addView(divider, line);
                LinearLayout row = new LinearLayout(host);
                row.setGravity(Gravity.TOP);
                card.addView(row, block(12));
                TextView company = text(row, str(R.string.daily_company, ++index, receipt.company), 15, WHITE, 0);
                company.setLayoutParams(new LinearLayout.LayoutParams(0, WRAP, 1));
                TextView amount = text(row, receipt.turnover, 15, receipt.voided ? WARN : MINT, 0);
                amount.setGravity(Gravity.END);
                amount.setMaxWidth(dp(130));
                LinearLayout.LayoutParams right = new LinearLayout.LayoutParams(WRAP, WRAP);
                right.setMarginStart(dp(6));
                amount.setLayoutParams(right);
                text(card, str(receipt.voided ? R.string.issued_void : R.string.issued, receipt.issued),
                        13, receipt.voided ? WARN : GRAY, 4);
            }
        }
        if (model.busy != null) {
            hint(model.busy == Job.REPORT ? R.string.loading_receipts : R.string.working);
            return;
        }
        notice(model.reportMessage, model.reportCode);
        if (day != null && day.rows.isEmpty()) hint(R.string.no_day);
        if (day != null && day.more)
            button(model.reportMessage == 0 ? R.string.show_more : R.string.retry_action, true, model::loadMore);
        button(R.string.refresh, day == null, () -> model.loadDay(model.day));
    }

    private void totalsReport(boolean quarter) {
        Button choose = button(quarter ? R.string.choose_period : R.string.choose_month, false,
                quarter ? this::chooseQuarter : this::chooseMonth);
        choose.setText(str(R.string.quarter_selector, quarter ? periodLabel(model.period) : monthLabel(model.month)));
        if (model.busy != null) {
            hint(model.busy == Job.SUBMIT ? R.string.submitting : R.string.loading_report);
            return;
        }
        notice(model.reportMessage, model.reportCode);
        QuarterReport r = quarter ? model.report : model.monthly;
        if (r != null) {
            if (r.receipts == 0) hint(quarter ? R.string.no_receipts : R.string.no_month);
            LinearLayout totals = box();
            if (r.limit != null && r.split && r.limit > 0) {
                FrameLayout chart = new FrameLayout(host);
                totals.addView(chart, MATCH, dp(195));
                QuarterRing ring = new QuarterRing(host, r);
                chart.addView(ring, MATCH, MATCH);
                TextView center = new TextView(host);
                center.setGravity(Gravity.CENTER);
                center.setText(QuarterReport.mkd(r.refund, true));
                center.setTextSize(18);
                center.setTextColor(WHITE);
                chart.addView(center, MATCH, MATCH);
                legend(totals, R.string.domestic, QuarterRing.GREEN, ring.percent(0));
                legend(totals, R.string.foreign, QuarterRing.BLUE, ring.percent(1));
                if (r.legacy != 0) legend(totals, R.string.legacy, QuarterRing.PINK, ring.percent(2));
                legend(totals, R.string.remaining, QuarterRing.GRAY, ring.percent(3));
            }
            metric(totals, R.string.refund, QuarterReport.mkd(r.refund, quarter));
            if (r.limit != null) {
                metric(totals, R.string.remaining, QuarterReport.mkd(r.remaining(), true));
                if (r.excess() > 0) metric(totals, R.string.excess, QuarterReport.mkd(r.excess(), true));
            } else if (quarter) text(totals, str(R.string.no_limit), 14, GRAY, 6);
            LinearLayout stats = box();
            metric(stats, R.string.turnover, QuarterReport.mkd(r.turnover, false));
            metric(stats, R.string.vat, QuarterReport.mkd(r.vat, false));
            if (r.split) {
                metric(stats, R.string.domestic, QuarterReport.mkd(r.domestic, false));
                metric(stats, R.string.foreign, QuarterReport.mkd(r.other, false));
            }
            if (r.legacy != 0) metric(stats, R.string.legacy, QuarterReport.mkd(r.legacy, false));
            metric(stats, R.string.count_receipts, Integer.toString(r.receipts));
        }
        button(R.string.refresh, r == null, () -> {
            if (quarter) model.loadReport(model.period);
            else model.loadMonth(model.month);
        });
    }

    private void legend(LinearLayout target, int label, int color, double percent) {
        LinearLayout row = new LinearLayout(host);
        row.setGravity(Gravity.CENTER_VERTICAL);
        target.addView(row, block(9));
        View dot = new View(host);
        dot.setBackground(fill(color, 9));
        row.addView(dot, dp(11), dp(11));
        TextView name = text(row, str(label), 13, GRAY, 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, WRAP, 1);
        lp.setMargins(dp(8), 0, dp(8), 0);
        name.setLayoutParams(lp);
        text(row, String.format(language.locale, "%.1f%%", percent), 14, WHITE, 0)
                .setLayoutParams(new LinearLayout.LayoutParams(WRAP, WRAP));
    }

    private void metric(LinearLayout target, int label, String value) {
        text(target, str(label), 14, GRAY, target.getChildCount() == 0 ? 0 : 16);
        text(target, value, 20, MINT, 2);
    }
}
