package com.termux.app;

import android.app.Activity;
import androidx.appcompat.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.appcompat.widget.AppCompatButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Offline help/guide for Android. Reads the same local help source as Windows: assets/flux-help/help.json
 * (source of truth: docs/help/help.json in the Desktop repository).
 */
final class FluxHelp {
    private FluxHelp() {}

    static final class Article {
        String id = "", category = "", title = "", summary = "", body = "";
        final List<String> keys = new ArrayList<>(), related = new ArrayList<>(), otherTitles = new ArrayList<>();
    }
    static final class Category { String id = "", title = ""; }
    static final class WizardStep { String title = "", text = ""; }
    static final class Wizard { String id = "", title = "", helpId = ""; final List<WizardStep> steps = new ArrayList<>(); }

    private static List<Article> articles;
    private static List<Category> categories;
    private static List<Wizard> wizards;
    private static boolean russian = true;

    private static String tr(Context c, String ru, String en) {
        String lang = c.getResources().getConfiguration().locale.getLanguage();
        if (lang == null || lang.isEmpty()) lang = Locale.getDefault().getLanguage();
        return "ru".equals(lang) ? ru : en;
    }

    private static String readAsset(Context c, String name) throws Exception {
        try (InputStream in = c.getAssets().open(name)) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[8192]; int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static synchronized void load(Context c) {
        if (articles != null && russian == "ru".equals(Locale.getDefault().getLanguage())) return;
        Context app = c.getApplicationContext() != null ? c.getApplicationContext() : c;
        russian = "ru".equals(Locale.getDefault().getLanguage());
        articles = new ArrayList<>(); categories = new ArrayList<>(); wizards = new ArrayList<>();
        try {
            JSONObject root = new JSONObject(readAsset(app, "flux-help/help.json"));
            JSONArray cats = root.optJSONArray("categories");
            if (cats != null) for (int i = 0; i < cats.length(); i++) {
                JSONObject o = cats.optJSONObject(i); if (o == null) continue;
                Category cat = new Category(); cat.id = o.optString("id"); JSONObject t = o.optJSONObject("title"); cat.title = t == null ? cat.id : t.optString(russian ? "ru" : "en", cat.id); categories.add(cat);
            }
            JSONArray arr = root.optJSONArray("articles");
            if (arr != null) for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i); if (o == null) continue;
                Article a = new Article(); a.id = o.optString("id"); a.category = o.optString("category");
                a.title = loc(o.optJSONObject("title")); a.summary = loc(o.optJSONObject("summary")); a.body = loc(o.optJSONObject("body"));
                JSONArray k = o.optJSONArray("keys"); if (k != null) for (int j = 0; j < k.length(); j++) a.keys.add(k.optString(j));
                JSONArray r = o.optJSONArray("related"); if (r != null) for (int j = 0; j < r.length(); j++) a.related.add(r.optString(j));
                articles.add(a);
            }
            JSONArray ws = root.optJSONArray("wizards");
            if (ws != null) for (int i = 0; i < ws.length(); i++) {
                JSONObject o = ws.optJSONObject(i); if (o == null) continue;
                Wizard w = new Wizard(); w.id = o.optString("id"); w.title = loc(o.optJSONObject("title")); w.helpId = o.optString("helpId");
                JSONArray st = o.optJSONArray("steps");
                if (st != null) for (int j = 0; j < st.length(); j++) {
                    JSONObject s = st.optJSONObject(j); if (s == null) continue;
                    WizardStep step = new WizardStep(); step.title = loc(s.optJSONObject("title")); step.text = loc(s.optJSONObject("text")); w.steps.add(step);
                }
                wizards.add(w);
            }
        } catch (Throwable ignored) { /* empty help must never crash the app */ }
    }

    private static String loc(JSONObject o) { return o == null ? "" : o.optString(russian ? "ru" : "en", o.optString("ru", "")); }

    static List<Article> articles(Context c) { load(c); return new ArrayList<>(articles); }
    static List<Category> categories(Context c) { load(c); return new ArrayList<>(categories); }
    static List<Wizard> wizards(Context c) { load(c); return new ArrayList<>(wizards); }
    static boolean isRussian(Context c) { load(c); return russian; }

    static Article find(Context c, String id) {
        load(c); if (id == null) return null;
        for (Article a : articles) if (id.equalsIgnoreCase(a.id)) return a;
        return null;
    }

    static List<Article> search(Context c, String query) {
        load(c);
        List<Article> out = new ArrayList<>();
        String q = query == null ? "" : query.trim().toLowerCase(Locale.ROOT);
        for (Article a : articles) {
            if (q.isEmpty() || a.title.toLowerCase(Locale.ROOT).contains(q) || a.summary.toLowerCase(Locale.ROOT).contains(q) || a.body.toLowerCase(Locale.ROOT).contains(q) || a.id.contains(q)) out.add(a);
            else { for (String k : a.keys) if (k.toLowerCase(Locale.ROOT).contains(q)) { out.add(a); break; } }
        }
        return out;
    }

    /** Returns the article id for a screen title/key, or null when the screen is a help screen or has no matching article. */
    static String contextArticleId(Context c, String titleOrKey) {
        load(c);
        if (titleOrKey == null) return null;
        String t = titleOrKey.trim();
        if (t.isEmpty()) return null;
        if (t.startsWith("Помощь") || t.startsWith("Help") || t.startsWith("Справка") || t.startsWith("Справка:")) return null;
        for (Article a : articles) if (t.equalsIgnoreCase(a.title) || t.equalsIgnoreCase(a.id)) return a.id;
        String lower = t.toLowerCase(Locale.ROOT);
        for (Article a : articles) for (String k : a.keys) {
            String kl = k.toLowerCase(Locale.ROOT);
            if (kl.length() >= 4 && (lower.contains(kl) || kl.contains(lower))) return a.id;
        }
        return null;
    }

    /** Contextual help entry used in the header of FluxUi screens ("?" button). */
    static void showForTitle(Activity a, String title) {
        String id = contextArticleId(a, title);
        if (id != null) show(a, id);
    }

    /** Small "Как пользоваться" button for custom-built screens. */
    static AppCompatButton contextButton(final Activity a, final String articleId) {
        FluxUi ui = new FluxUi(a);
        AppCompatButton b = ui.button(ui.tr("Как пользоваться", "How to use"), false, () -> show(a, articleId));
        b.setTextSize(12.5f);
        b.setMinHeight(ui.dp(40)); b.setMinimumHeight(ui.dp(40));
        return b;
    }

    static void show(final Activity a, final String articleId) {
        load(a);
        Article article = find(a, articleId);
        if (article == null) article = find(a, "quickstart");
        if (article == null) return;
        final FluxUi ui = new FluxUi(a);
        FluxUi.Screen screen = ui.screen(ui.tr("Справка: ", "Help: ") + article.title);
        LinearLayout body = screen.body;
        addArticleBody(a, ui, body, article, true);
        screen.show();
    }

    private static void addArticleBody(final Activity a, final FluxUi ui, final LinearLayout body, final Article article, boolean showGuideButton) {
        load(a);
        String catTitle = article.category;
        for (Category c : categories) if (c.id.equals(article.category)) catTitle = c.title;
        TextView cat = ui.text(catTitle.toUpperCase(Locale.ROOT), 11, ui.p.primary); cat.setTypeface(Typeface.DEFAULT_BOLD);
        body.addView(cat);
        TextView title = ui.text(article.title, 22, ui.p.text); title.setTypeface(Typeface.DEFAULT_BOLD); title.setPadding(0, ui.dp(6), 0, ui.dp(4)); body.addView(title);
        TextView summary = ui.text(article.summary, 14, ui.p.muted); summary.setPadding(0, 0, 0, ui.dp(10)); body.addView(summary);
        LinearLayout card = ui.card(body);
        TextView text = ui.text(article.body, 14, ui.p.text); text.setLineSpacing(ui.dp(3), 1f); card.addView(text);
        if (!article.related.isEmpty()) {
            TextView rt = ui.text(ui.tr("Связанные статьи", "Related articles"), 14, ui.p.text); rt.setTypeface(Typeface.DEFAULT_BOLD); rt.setPadding(0, ui.dp(8), 0, ui.dp(6)); body.addView(rt);
            for (String relId : article.related) {
                final Article rel = find(a, relId); if (rel == null) continue;
                AppCompatButton b = ui.button(rel.title, false, () -> show(a, rel.id));
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.bottomMargin = ui.dp(6);
                body.addView(b, lp);
            }
        }
        if (showGuideButton) {
            AppCompatButton guide = ui.button(ui.tr("Открыть общее руководство", "Open the full guide"), true, () -> openGuide(a));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.topMargin = ui.dp(8);
            body.addView(guide, lp);
        }
    }

    /** General guide: quick start, search, categories, article list, wizards. */
    static void openGuide(final Activity a) {
        load(a);
        final FluxUi ui = new FluxUi(a);
        FluxUi.Screen screen = ui.screen(ui.tr("Помощь и руководство", "Help and guide"));
        final LinearLayout body = screen.body;
        final LinearLayout list = new LinearLayout(a); list.setOrientation(LinearLayout.VERTICAL);
        final String[] category = {""};
        final String[] query = {""};

        // Quick start card
        final Article qs = find(a, "quickstart");
        if (qs != null) {
            LinearLayout qc = ui.card(body);
            TextView qt = ui.text(ui.tr("Быстрый старт", "Quick start"), 16, ui.p.primary); qt.setTypeface(Typeface.DEFAULT_BOLD); qc.addView(qt);
            TextView qsText = ui.text(qs.summary, 13, ui.p.muted); qsText.setPadding(0, ui.dp(4), 0, ui.dp(8)); qc.addView(qsText);
            qc.addView(ui.button(ui.tr("Открыть быстрый старт", "Open quick start"), true, () -> show(a, "quickstart")));
        }

        // Search
        final EditText search = new EditText(a);
        search.setHint(ui.tr("Поиск по заголовкам и содержимому справки", "Search help titles and content"));
        search.setHintTextColor(ui.p.muted); search.setTextColor(ui.p.text); search.setTextSize(14); search.setSingleLine(true);
        search.setPadding(ui.dp(12), ui.dp(10), ui.dp(12), ui.dp(10));
        search.setBackground(ui.shape(ui.p.elevated, 12));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); slp.bottomMargin = ui.dp(10);
        body.addView(search, slp);

        // Category chips in horizontal scroll
        HorizontalScrollView chipScroll = new HorizontalScrollView(a); chipScroll.setHorizontalScrollBarEnabled(false);
        final LinearLayout chips = new LinearLayout(a); chips.setOrientation(LinearLayout.HORIZONTAL);
        chipScroll.addView(chips);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT); clp.bottomMargin = ui.dp(8);
        body.addView(chipScroll, clp);

        body.addView(list);

        final Runnable[] render = new Runnable[1];
        final Runnable rebuildChips = () -> { };
        // build chips: "Все" + categories
        final List<String[]> chipData = new ArrayList<>();
        chipData.add(new String[]{"", ui.tr("Все", "All")});
        for (Category c : categories) chipData.add(new String[]{c.id, c.title});
        final List<TextView> chipViews = new ArrayList<>();
        final Runnable refreshChips = () -> {
            for (int i = 0; i < chipViews.size(); i++) {
                boolean active = chipData.get(i)[0].equals(category[0]);
                chipViews.get(i).setTextColor(active ? ui.p.onPrimary : ui.p.text);
                chipViews.get(i).setBackground(ui.shape(active ? ui.p.primary : ui.p.elevated, 18));
            }
        };
        for (final String[] cd : chipData) {
            TextView chip = ui.text(cd[1], 13, ui.p.text);
            chip.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT); lp.rightMargin = ui.dp(6);
            chip.setOnClickListener(v -> { category[0] = cd[0]; refreshChips.run(); render[0].run(); });
            chipViews.add(chip); chips.addView(chip, lp);
        }
        refreshChips.run();

        render[0] = () -> {
            list.removeAllViews();
            List<Article> found = new ArrayList<>();
            String q = query[0].trim().toLowerCase(Locale.ROOT);
            for (Article x : search(a, q)) {
                if (!category[0].isEmpty() && !category[0].equals(x.category)) continue;
                found.add(x);
            }
            if (found.isEmpty()) {
                TextView empty = ui.text(ui.tr("Ничего не найдено. Измените запрос или выберите другой раздел.", "Nothing found. Change the query or choose another topic."), 13, ui.p.muted);
                empty.setPadding(0, ui.dp(8), 0, ui.dp(12)); list.addView(empty);
            }
            for (final Article x : found) {
                LinearLayout c = ui.card(list);
                TextView t = ui.text(x.title, 15, ui.p.text); t.setTypeface(Typeface.DEFAULT_BOLD); c.addView(t);
                TextView s = ui.text(x.summary, 13, ui.p.muted); s.setPadding(0, ui.dp(3), 0, ui.dp(6)); c.addView(s);
                c.addView(ui.button(ui.tr("Открыть", "Open"), false, () -> show(a, x.id)));
            }
        };
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(Editable s) { query[0] = s == null ? "" : s.toString(); render[0].run(); }
        });

        // Wizards section
        TextView wt = ui.text(ui.tr("Мастера настройки", "Setup wizards"), 15, ui.p.text); wt.setTypeface(Typeface.DEFAULT_BOLD); wt.setPadding(0, ui.dp(12), 0, ui.dp(6)); body.addView(wt);
        for (final Wizard w : wizards) {
            LinearLayout c = ui.card(body);
            c.addView(ui.text(w.title, 14, ui.p.text));
            c.addView(ui.text(ui.tr("Пошаговый мастер · ", "Step-by-step wizard · ") + w.steps.size() + ui.tr(" шагов", " steps"), 12, ui.p.muted));
            c.addView(ui.button(ui.tr("Запустить мастер", "Start wizard"), false, () -> showWizard(a, w, 0)));
        }
        render[0].run();
        screen.show();
    }

    static void showWizard(final Activity a, final Wizard w, final int step) {
        load(a);
        if (w.steps.isEmpty()) return;
        final boolean ru = russian;
        final int i = Math.max(0, Math.min(w.steps.size() - 1, step));
        final WizardStep s = w.steps.get(i);
        boolean last = i == w.steps.size() - 1;
        String title = w.title + " · " + (ru ? "шаг " : "step ") + (i + 1) + "/" + w.steps.size();
        FluxDialog.Builder b = new FluxDialog.Builder(a).setTitle(title).setMessage(s.title + "\n\n" + s.text)
            .setPositiveButton(last ? (ru ? "Готово" : "Finish") : (ru ? "Далее" : "Next"), (d, which) -> {
                if (last) show(a, w.helpId); else showWizard(a, w, i + 1);
            })
            .setNeutralButton(ru ? "Справка" : "Help", (d, which) -> show(a, w.helpId));
        if (i > 0) b.setNegativeButton(ru ? "Назад" : "Back", (d, which) -> showWizard(a, w, i - 1));
        else b.setNegativeButton(ru ? "Отмена" : "Cancel", (d, which) -> openGuide(a));
        b.show();
    }
}
