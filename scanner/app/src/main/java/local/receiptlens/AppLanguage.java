package local.receiptlens;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Locale;

enum AppLanguage {
    MK("mk", R.string.language_mk, 1),
    EN("en", R.string.language_en, 0);

    final Locale locale;
    final int label, apiCode;

    AppLanguage(String tag, int label, int apiCode) {
        this.locale = Locale.forLanguageTag(tag);
        this.label = label;
        this.apiCode = apiCode;
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences("display", Context.MODE_PRIVATE);
    }

    static AppLanguage read(Context context) {
        String tag = preferences(context).getString("language", null);
        for (AppLanguage language : values()) {
            if (language.locale.getLanguage().equals(tag)) return language;
        }
        Locale match = context.getResources().getConfiguration().getLocales()
                .getFirstMatch(new String[]{"mk", "en"});
        return match != null && "mk".equals(match.getLanguage()) ? MK : EN;
    }

    void save(Context context) {
        preferences(context).edit().putString("language", locale.getLanguage()).apply();
    }
}
