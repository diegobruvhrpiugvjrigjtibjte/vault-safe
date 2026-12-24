package com.vaultsemplice.safe;

import android.app.Activity;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.GridView;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** The contents of the safe: grid, categories, search, selection, adding and exporting. */
final class Home {
    static final String NOTE_MIME = "text/x-vault-safe-note";
    private static final String[] FILTERS = {"all", SafeStore.PHOTO, SafeStore.VIDEO, SafeStore.DOC, SafeStore.NOTE, SafeStore.AUDIO, SafeStore.OTHER, "fav"};

    private final MainActivity a;
    String filter = "all";
    private String query = "";
    private boolean searching;
    private final Set<String> selected = new LinkedHashSet<>();
    private boolean selecting;
    List<SafeStore.Item> shown = new ArrayList<>();

    private GridView grid;
    private Adapter adapter;
    private LinearLayout chips;
    private TextView summary;
    private LinearLayout titleRow;
    private LinearLayout selectionRow;
    private TextView selectionCount;
    private View empty;
    private View fab;
    private int columns = 3;

    Home(MainActivity a) {
        this.a = a;
    }

    private Ui ui() {
        return a.ui;
    }

    private SafeStore store() {
        return a.store;
    }

    // ------------------------------------------------------------------ screen

    void show() {
        a.viewer.leave();
        a.rerenderAction = this::show;
        Ui ui = ui();
        FrameLayout screen = new FrameLayout(a);
        LinearLayout col = ui.vertical();
        screen.addView(col, new FrameLayout.LayoutParams(-1, -1));

        titleRow = ui.row();
        titleRow.setPadding(ui.dp(20), ui.dp(8), ui.dp(6), 0);
        TextView title = ui.text(L.t("Safe", "Cassaforte"), 30, ui.text, true);
        titleRow.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        titleRow.addView(a.iconButton(R.drawable.ic_search, ui.text, v -> toggleSearch()));
        titleRow.addView(a.iconButton(R.drawable.ic_sort, ui.text, v -> sortSheet()));
        titleRow.addView(a.iconButton(R.drawable.ic_lock, ui.text, v -> a.app.lock()));
        titleRow.addView(a.iconButton(R.drawable.ic_settings, ui.text, v -> a.settings.show()));
        col.addView(titleRow, new LinearLayout.LayoutParams(-1, -2));

        selectionRow = ui.row();
        selectionRow.setPadding(ui.dp(6), ui.dp(8), ui.dp(6), 0);
        selectionRow.setVisibility(View.GONE);
        selectionRow.addView(a.iconButton(R.drawable.ic_close, ui.text, v -> endSelection()));
        selectionCount = ui.text("", 20, ui.text, true);
        selectionRow.addView(selectionCount, new LinearLayout.LayoutParams(0, -2, 1f));
        selectionRow.addView(a.iconButton(R.drawable.ic_check_circle, ui.text, v -> selectAll()));
        selectionRow.addView(a.iconButton(R.drawable.ic_star_border, ui.text, v -> toggleFav(selectedItems())));
        selectionRow.addView(a.iconButton(R.drawable.ic_share, ui.text, v -> share(selectedItems())));
        selectionRow.addView(a.iconButton(R.drawable.ic_export, ui.text, v -> exportCopies(selectedItems())));
        selectionRow.addView(a.iconButton(R.drawable.ic_delete, ui.danger, v -> confirmDelete(selectedItems())));
        col.addView(selectionRow, new LinearLayout.LayoutParams(-1, -2));

        summary = ui.text("", 14, ui.muted, false);
        summary.setPadding(ui.dp(22), 0, ui.dp(22), ui.dp(6));
        col.addView(summary);

        EditText search = ui.field(L.t("Search by name", "Cerca per nome"), false, false);
        search.setText(query);
        search.setVisibility(searching ? View.VISIBLE : View.GONE);
        search.setTag("search");
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(-1, -2);
        sp.setMargins(ui.dp(18), ui.dp(4), ui.dp(18), ui.dp(4));
        col.addView(search, sp);
        search.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int x, int y, int z) {}
            public void onTextChanged(CharSequence s, int x, int y, int z) {}
            public void afterTextChanged(android.text.Editable s) {
                query = s.toString().trim();
                refresh();
            }
        });

        HorizontalScrollView hs = new HorizontalScrollView(a);
        hs.setHorizontalScrollBarEnabled(false);
        chips = ui.row();
        chips.setPadding(ui.dp(16), ui.dp(6), ui.dp(16), ui.dp(10));
        hs.addView(chips);
        col.addView(hs, new LinearLayout.LayoutParams(-1, -2));

        FrameLayout gridBox = new FrameLayout(a);
        grid = new GridView(a);
        int widthDp = (int) (a.getResources().getDisplayMetrics().widthPixels / a.getResources().getDisplayMetrics().density);
        columns = Math.max(3, Math.min(7, widthDp / 125));
        grid.setNumColumns(columns);
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        grid.setHorizontalSpacing(ui.dp(4));
        grid.setVerticalSpacing(ui.dp(4));
        grid.setPadding(ui.dp(12), 0, ui.dp(12), ui.dp(110));
        grid.setClipToPadding(false);
        grid.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        grid.setVerticalScrollBarEnabled(false);
        adapter = new Adapter();
        grid.setAdapter(adapter);
        grid.setOnItemClickListener((p, v, pos, id) -> onTap(pos));
        grid.setOnItemLongClickListener((p, v, pos, id) -> {
            v.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            toggleSelect(shown.get(pos));
            return true;
        });
        gridBox.addView(grid, new FrameLayout.LayoutParams(-1, -1));
        empty = emptyState();
        gridBox.addView(empty, new FrameLayout.LayoutParams(-1, -1));
        col.addView(gridBox, new LinearLayout.LayoutParams(-1, 0, 1f));

        fab = fabButton();
        FrameLayout.LayoutParams fp = new FrameLayout.LayoutParams(ui.dp(62), ui.dp(62), Gravity.BOTTOM | Gravity.END);
        fp.setMargins(0, 0, ui.dp(22), ui.dp(22));
        screen.addView(fab, fp);

        a.setScreen(screen, this::onBack, false);
        a.resizeAction = this::show;
        if (selecting) updateSelectionBar();
        refresh();
    }

    private void onBack() {
        if (selecting) endSelection();
        else if (searching) toggleSearch();
        else if (!"all".equals(filter)) {
            filter = "all";
            refresh();
        } else {
            a.moveTaskToBack(true);
        }
    }

    private View fabButton() {
        Ui ui = ui();
        ImageView b = new ImageView(a);
        b.setImageResource(R.drawable.ic_add);
        b.setColorFilter(Color.WHITE);
        int p = ui.dp(17);
        b.setPadding(p, p, p, p);
        b.setBackground(ui.ripple(ui.circle(ui.accent), 31));
        b.setElevation(ui.dp(6));
        b.setContentDescription(L.t("Add", "Aggiungi"));
        b.setOnClickListener(v -> addSheet());
        ui.pressEffect(b);
        return b;
    }

    private View emptyState() {
        Ui ui = ui();
        LinearLayout box = ui.vertical();
        box.setGravity(Gravity.CENTER);
        box.setPadding(ui.dp(40), 0, ui.dp(40), ui.dp(80));
        DialView d = new DialView(a, ui);
        box.addView(d, new LinearLayout.LayoutParams(ui.dp(120), ui.dp(120)));
        TextView t = ui.text(L.t("Your safe is empty", "La cassaforte è vuota"), 20, ui.text, true);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, ui.dp(18), 0, 0);
        box.addView(t);
        TextView s = ui.text(L.t("Tap + to add photos, videos, documents or notes. They are encrypted before they are saved.",
            "Tocca + per aggiungere foto, video, documenti o note. Vengono cifrati prima di essere salvati."), 15, ui.muted, false);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, ui.dp(8), 0, 0);
        box.addView(s);
        box.setTag("empty");
        return box;
    }

    void refresh() {
        if (grid == null || !store().isOpen()) return;
        Ui ui = ui();
        List<SafeStore.Item> all = store().items();
        int[] counts = new int[FILTERS.length];
        for (SafeStore.Item it : all) {
            counts[0]++;
            for (int i = 1; i < FILTERS.length; i++) {
                if (FILTERS[i].equals(it.kind) || ("fav".equals(FILTERS[i]) && it.fav)) counts[i]++;
            }
        }
        shown = new ArrayList<>();
        String q = query.toLowerCase(Locale.ROOT);
        for (SafeStore.Item it : all) {
            boolean match = "all".equals(filter) || filter.equals(it.kind) || ("fav".equals(filter) && it.fav);
            if (match && (q.isEmpty() || it.name.toLowerCase(Locale.ROOT).contains(q))) shown.add(it);
        }
        SafeStore.sort(shown, a.app.prefs.getString("sort", "newest"));
        selected.retainAll(ids(all));

        chips.removeAllViews();
        for (int i = 0; i < FILTERS.length; i++) {
            if (i > 0 && counts[i] == 0 && !FILTERS[i].equals(filter)) continue;
            String f = FILTERS[i];
            boolean on = f.equals(filter);
            TextView chip = ui.text(L.kindName(f) + (counts[i] > 0 ? "  " + counts[i] : ""), 14, on ? (ui.dark ? Color.rgb(11, 13, 23) : Color.WHITE) : ui.text, true);
            chip.setPadding(ui.dp(14), ui.dp(8), ui.dp(14), ui.dp(8));
            chip.setBackground(ui.ripple(ui.shape(on ? ui.accent : ui.field, 0, 0, 18), 18));
            chip.setOnClickListener(v -> {
                filter = f;
                refresh();
                grid.setSelection(0);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.setMargins(ui.dp(3), 0, ui.dp(3), 0);
            chips.addView(chip, lp);
        }
        long total = 0;
        for (SafeStore.Item it : all) total += it.size;
        summary.setText(all.isEmpty() ? L.t("Encrypted on this phone with AES-256-GCM", "Cifrata su questo telefono con AES-256-GCM")
            : L.items(all.size()) + " · " + L.size(total) + " · AES-256-GCM");
        empty.setVisibility(all.isEmpty() ? View.VISIBLE : View.GONE);
        if (!all.isEmpty() && shown.isEmpty()) {
            empty.setVisibility(View.GONE);
        }
        adapter.notifyDataSetChanged();
        if (selecting) updateSelectionBar();
    }

    private static Set<String> ids(List<SafeStore.Item> list) {
        Set<String> s = new LinkedHashSet<>();
        for (SafeStore.Item it : list) s.add(it.id);
        return s;
    }

    private void toggleSearch() {
        searching = !searching;
        View search = ((View) grid.getParent().getParent()).findViewWithTag("search");
        if (search != null) {
            search.setVisibility(searching ? View.VISIBLE : View.GONE);
            if (searching) a.showKeyboard((EditText) search);
            else {
                ((EditText) search).setText("");
                a.hideKeyboard();
            }
        }
    }

    private void sortSheet() {
        LinearLayout body = a.sheet(L.t("Sort", "Ordina"), null);
        String current = a.app.prefs.getString("sort", "newest");
        String[][] options = {
            {"newest", L.t("Newest first", "Più recenti")},
            {"oldest", L.t("Oldest first", "Meno recenti")},
            {"name", L.t("Name", "Nome")},
            {"size", L.t("Size", "Dimensione")},
        };
        for (String[] o : options) {
            LinearLayout row = a.sheetAction(o[0].equals(current) ? R.drawable.ic_check : R.drawable.ic_sort, o[1], null, ui().accent, () -> {
                a.app.prefs.edit().putString("sort", o[0]).apply();
                a.closeSheet();
                refresh();
            });
            body.addView(row);
        }
    }

    // ------------------------------------------------------------------ grid

    private final class Holder {
        FrameLayout tile;
        ImageView image;
        LinearLayout plain;
        ImageView icon;
        TextView name;
        TextView ext;
        LinearLayout note;
        TextView noteTitle;
        TextView noteText;
        TextView duration;
        ImageView star;
        View dim;
        ImageView check;
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return shown.size();
        }

        @Override
        public Object getItem(int p) {
            return shown.get(p);
        }

        @Override
        public long getItemId(int p) {
            return p;
        }

        @Override
        public View getView(int pos, View convert, ViewGroup parent) {
            Holder h = convert == null ? null : (Holder) convert.getTag(R.id.holder);
            if (h == null) h = makeTile();
            int side = grid.getColumnWidth() > 0 ? grid.getColumnWidth() : ui().dp(110);
            h.tile.setLayoutParams(new GridView.LayoutParams(-1, side));
            bind(h, shown.get(pos));
            return h.tile;
        }
    }

    private Holder makeTile() {
        Ui ui = ui();
        Holder h = new Holder();
        h.tile = new FrameLayout(a);
        h.tile.setBackground(ui.shape(ui.field, 0, 0, 10));
        h.tile.setClipToOutline(true);
        h.image = new ImageView(a);
        h.image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.tile.addView(h.image, new FrameLayout.LayoutParams(-1, -1));

        h.plain = ui.vertical();
        h.plain.setGravity(Gravity.CENTER);
        h.plain.setPadding(ui.dp(8), ui.dp(8), ui.dp(8), ui.dp(8));
        h.icon = new ImageView(a);
        h.plain.addView(h.icon, new LinearLayout.LayoutParams(ui.dp(30), ui.dp(30)));
        h.ext = ui.text("", 11, ui.muted, true);
        h.ext.setPadding(0, ui.dp(4), 0, 0);
        h.plain.addView(h.ext);
        h.name = ui.text("", 12, ui.text, false);
        h.name.setGravity(Gravity.CENTER);
        h.name.setMaxLines(2);
        h.name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        h.name.setPadding(0, ui.dp(4), 0, 0);
        h.plain.addView(h.name, new LinearLayout.LayoutParams(-1, -2));
        h.tile.addView(h.plain, new FrameLayout.LayoutParams(-1, -1));

        h.note = ui.vertical();
        h.note.setPadding(ui.dp(10), ui.dp(10), ui.dp(10), ui.dp(10));
        h.note.setBackground(ui.shape(ui.starSoft, 0, 0, 10));
        h.noteTitle = ui.text("", 13, ui.text, true);
        h.noteTitle.setMaxLines(2);
        h.noteTitle.setEllipsize(TextUtils.TruncateAt.END);
        h.note.addView(h.noteTitle);
        h.noteText = ui.text("", 11, ui.muted, false);
        h.noteText.setPadding(0, ui.dp(4), 0, 0);
        h.noteText.setEllipsize(TextUtils.TruncateAt.END);
        h.note.addView(h.noteText);
        h.tile.addView(h.note, new FrameLayout.LayoutParams(-1, -1));

        h.duration = ui.text("", 11, Color.WHITE, true);
        h.duration.setPadding(ui.dp(6), ui.dp(2), ui.dp(7), ui.dp(2));
        h.duration.setBackground(ui.shape(Color.argb(150, 0, 0, 0), 0, 0, 8));
        h.duration.setCompoundDrawablePadding(ui.dp(2));
        h.duration.setCompoundDrawablesRelative(ui.tinted(R.drawable.ic_play, Color.WHITE, 12), null, null, null);
        FrameLayout.LayoutParams dl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END);
        dl.setMargins(0, 0, ui.dp(5), ui.dp(5));
        h.tile.addView(h.duration, dl);

        h.star = new ImageView(a);
        h.star.setImageResource(R.drawable.ic_star);
        h.star.setColorFilter(ui.star);
        h.star.setBackground(ui.circle(Color.argb(110, 0, 0, 0)));
        h.star.setPadding(ui.dp(3), ui.dp(3), ui.dp(3), ui.dp(3));
        FrameLayout.LayoutParams sl = new FrameLayout.LayoutParams(ui.dp(22), ui.dp(22), Gravity.TOP | Gravity.END);
        sl.setMargins(0, ui.dp(5), ui.dp(5), 0);
        h.tile.addView(h.star, sl);

        h.dim = new View(a);
        h.dim.setBackgroundColor(Color.argb(90, Color.red(ui.accent), Color.green(ui.accent), Color.blue(ui.accent)));
        h.tile.addView(h.dim, new FrameLayout.LayoutParams(-1, -1));
        h.check = new ImageView(a);
        FrameLayout.LayoutParams cl = new FrameLayout.LayoutParams(ui.dp(24), ui.dp(24), Gravity.TOP | Gravity.START);
        cl.setMargins(ui.dp(6), ui.dp(6), 0, 0);
        h.tile.addView(h.check, cl);
        h.tile.setTag(R.id.holder, h);
        return h;
    }

    private void bind(Holder h, SafeStore.Item it) {
        Ui ui = ui();
        boolean isNote = SafeStore.NOTE.equals(it.kind);
        h.note.setVisibility(isNote ? View.VISIBLE : View.GONE);
        h.image.setVisibility(isNote ? View.GONE : View.VISIBLE);
        h.plain.setVisibility(View.GONE);
        h.image.setImageDrawable(null);
        if (isNote) {
            h.noteTitle.setText(it.name);
            int lines = Math.max(1, (grid.getColumnWidth() - ui.dp(60)) / ui.dp(14));
            h.noteText.setMaxLines(lines);
            Thumbs.note(it, h.noteText, text -> h.noteText.setText(noteBody(text)));
        } else {
            h.icon.setImageResource(iconFor(it));
            h.icon.setColorFilter(ui.accent);
            h.ext.setText(it.extension());
            h.name.setText(it.name);
            h.plain.setVisibility(it.thumb ? View.GONE : View.VISIBLE);
            Thumbs.load(it, h.image, b -> {
                h.image.setImageBitmap(b);
                if (b == null && it.thumb) h.plain.setVisibility(View.VISIBLE);
            });
        }
        boolean timed = (SafeStore.VIDEO.equals(it.kind) || SafeStore.AUDIO.equals(it.kind)) && it.duration > 0;
        h.duration.setVisibility(timed ? View.VISIBLE : View.GONE);
        if (timed) h.duration.setText(L.duration(it.duration));
        h.star.setVisibility(it.fav ? View.VISIBLE : View.GONE);
        boolean sel = selected.contains(it.id);
        h.dim.setVisibility(sel ? View.VISIBLE : View.GONE);
        h.check.setVisibility(selecting ? View.VISIBLE : View.GONE);
        if (selecting) {
            if (sel) {
                h.check.setImageResource(R.drawable.ic_check_circle);
                h.check.setColorFilter(Color.WHITE);
                h.check.setBackground(ui.circle(ui.accent));
            } else {
                h.check.setImageDrawable(null);
                h.check.setBackground(ui.shape(Color.argb(60, 0, 0, 0), Color.WHITE, 2, 12));
            }
        }
        h.tile.setContentDescription(it.name);
    }

    static String noteBody(String text) {
        int nl = text.indexOf('\n');
        return nl >= 0 ? text.substring(nl + 1).trim() : "";
    }

    static int iconFor(SafeStore.Item it) {
        switch (it.kind) {
            case SafeStore.PHOTO: return R.drawable.ic_photo;
            case SafeStore.VIDEO: return R.drawable.ic_video;
            case SafeStore.AUDIO: return R.drawable.ic_audio;
            case SafeStore.DOC: return R.drawable.ic_doc;
            case SafeStore.NOTE: return R.drawable.ic_note;
            default: return R.drawable.ic_file;
        }
    }

    private void onTap(int pos) {
        SafeStore.Item it = shown.get(pos);
        if (selecting) {
            toggleSelect(it);
            return;
        }
        if (SafeStore.NOTE.equals(it.kind)) showNote(it);
        else a.viewer.open(new ArrayList<>(shown), pos);
    }

    // ------------------------------------------------------------------ selection

    private void toggleSelect(SafeStore.Item it) {
        if (!selected.remove(it.id)) selected.add(it.id);
        selecting = !selected.isEmpty();
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }

    private void selectAll() {
        for (SafeStore.Item it : shown) selected.add(it.id);
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }

    void endSelection() {
        selecting = false;
        selected.clear();
        updateSelectionBar();
        adapter.notifyDataSetChanged();
    }

    private void updateSelectionBar() {
        if (titleRow == null) return;
        titleRow.setVisibility(selecting ? View.GONE : View.VISIBLE);
        selectionRow.setVisibility(selecting ? View.VISIBLE : View.GONE);
        selectionCount.setText(String.valueOf(selected.size()));
        fab.setVisibility(selecting ? View.GONE : View.VISIBLE);
    }

    private List<SafeStore.Item> selectedItems() {
        List<SafeStore.Item> list = new ArrayList<>();
        for (SafeStore.Item it : store().items()) if (selected.contains(it.id)) list.add(it);
        return list;
    }

    // ------------------------------------------------------------------ adding

    private void addSheet() {
        LinearLayout body = a.sheet(L.t("Add to the safe", "Aggiungi alla cassaforte"),
            L.t("Everything is encrypted on the phone before it is saved.", "Tutto viene cifrato sul telefono prima di essere salvato."));
        int c = ui().accent;
        body.addView(a.sheetAction(R.drawable.ic_photo, L.t("Photos and videos", "Foto e video"),
            L.t("From the gallery, one or many", "Dalla galleria, una o tante"), c, () -> {
                a.closeSheet();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {"image/*", "video/*"});
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                pick(i);
            }));
        body.addView(a.sheetAction(R.drawable.ic_import, L.t("Files and documents", "File e documenti"),
            L.t("PDF, Office, audio, anything", "PDF, Office, audio, qualsiasi file"), c, () -> {
                a.closeSheet();
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                i.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                pick(i);
            }));
        body.addView(a.sheetAction(R.drawable.ic_camera, L.t("Take a photo", "Scatta una foto"),
            L.t("Straight into the safe, not into the gallery", "Direttamente nella cassaforte, non nella galleria"), c, () -> {
                a.closeSheet();
                capture(false);
            }));
        body.addView(a.sheetAction(R.drawable.ic_video, L.t("Record a video", "Registra un video"), null, c, () -> {
            a.closeSheet();
            capture(true);
        }));
        body.addView(a.sheetAction(R.drawable.ic_edit, L.t("New note", "Nuova nota"),
            L.t("Codes, accounts, anything to keep private", "Codici, conti, tutto ciò che vuoi tenere privato"), c, () -> {
                a.closeSheet();
                showNote(null);
            }));
        body.addView(a.sheetAction(R.drawable.ic_lock, L.t("Open a .vault file", "Apri un file .vault"),
            L.t("Made with any Vault Semplice app", "Creato con qualsiasi app Vault Semplice"), c, () -> {
                a.closeSheet();
                pickVault();
            }));
    }

    private void pick(Intent i) {
        a.launch(i, (code, data) -> {
            if (code != Activity.RESULT_OK || data == null) return;
            List<Uri> uris = new ArrayList<>();
            ClipData clip = data.getClipData();
            if (clip != null) for (int k = 0; k < clip.getItemCount(); k++) uris.add(clip.getItemAt(k).getUri());
            else if (data.getData() != null) uris.add(data.getData());
            importUris(uris, true, null);
        });
    }

    private void capture(boolean video) {
        File dir = new File(a.getCacheDir(), "capture");
        dir.mkdirs();
        String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date());
        File f = new File(dir, (video ? "VID_" : "IMG_") + stamp + (video ? ".mp4" : ".jpg"));
        Uri out = OutProvider.uriFor(f, a.getCacheDir());
        Intent i = new Intent(video ? MediaStore.ACTION_VIDEO_CAPTURE : MediaStore.ACTION_IMAGE_CAPTURE);
        i.putExtra(MediaStore.EXTRA_OUTPUT, out);
        i.setClipData(ClipData.newRawUri("", out));
        i.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        a.launch(i, (code, data) -> {
            if (code != Activity.RESULT_OK) {
                f.delete();
                return;
            }
            if (f.length() > 0) {
                importUris(java.util.Collections.singletonList(Uri.fromFile(f)), false, f::delete);
            } else if (data != null && data.getData() != null) {
                // some camera apps ignore the destination and save in the gallery: import and offer to delete it there
                f.delete();
                importUris(java.util.Collections.singletonList(data.getData()), true, null);
            } else {
                a.toast(L.t("The camera did not return anything.", "La fotocamera non ha restituito nulla."));
            }
        });
    }

    @SuppressWarnings("deprecation") // the typed versions exist only from Android 13
    void importShared(Intent intent) {
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction())) {
            ArrayList<Uri> list = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (list != null) uris.addAll(list);
        } else {
            Uri u = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (u != null) uris.add(u);
        }
        if (uris.isEmpty()) {
            CharSequence text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
            if (text != null && text.length() > 0) {
                String subject = intent.getStringExtra(Intent.EXTRA_SUBJECT);
                saveNewNote(subject != null ? subject : firstLine(text.toString()), text.toString());
                a.toast(L.t("Saved as a note.", "Salvato come nota."));
                refresh();
            }
            return;
        }
        importUris(uris, false, null);
    }

    private static String firstLine(String text) {
        String t = text.trim();
        int nl = t.indexOf('\n');
        String line = nl >= 0 ? t.substring(0, nl) : t;
        return line.length() > 60 ? line.substring(0, 60) : line;
    }

    /** Encrypts the picked files one by one, then offers to delete the originals. */
    void importUris(List<Uri> uris, boolean offerDelete, Runnable after) {
        if (uris.isEmpty()) return;
        MainActivity.Busy busy = a.new Busy(L.t("Encrypting", "Cifratura in corso"), true);
        a.app.io.execute(() -> {
            List<Uri> done = new ArrayList<>();
            String failure = null;
            for (int i = 0; i < uris.size() && !busy.cancelled; i++) {
                Uri u = uris.get(i);
                Media.Picked p = Media.describe(a, u);
                int index = i;
                long size = p.size;
                busy.set((uris.size() > 1 ? (i + 1) + " / " + uris.size() + " · " : "") + p.name, uris.size() > 1 ? i * 1000L / uris.size() : -1);
                try {
                    Media.importUri(a, store(), u, written -> {
                        if (size > 0) {
                            long part = written * 1000L / size;
                            busy.set(null, uris.size() > 1 ? (index * 1000L + part) / uris.size() : part);
                        }
                        return !busy.cancelled;
                    });
                    done.add(u);
                } catch (java.util.concurrent.CancellationException e) {
                    break;
                } catch (Throwable e) {
                    failure = p.name + ": " + L.error(e);
                }
            }
            String fail = failure;
            busy.done();
            a.main.post(() -> {
                if (after != null) after.run();
                refresh();
                if (fail != null) a.toast(fail);
                else if (!done.isEmpty()) a.toast(L.t(L.items(done.size()) + " added to the safe.", L.items(done.size()) + " aggiunti alla cassaforte."));
                if (offerDelete && !done.isEmpty()) offerDeleteOriginals(done);
            });
        });
    }

    private void offerDeleteOriginals(List<Uri> uris) {
        LinearLayout body = a.sheet(L.t("Delete the originals?", "Eliminare gli originali?"),
            L.t("The files are now encrypted in the safe. The copies outside are still readable by the gallery and other apps.",
                "I file ora sono cifrati nella cassaforte. Le copie fuori restano leggibili dalla galleria e dalle altre app."));
        Button del = a.ui.dangerButton(uris.size() == 1 ? L.t("Delete the original", "Elimina l'originale")
            : L.t("Delete the " + uris.size() + " originals", "Elimina i " + uris.size() + " originali"));
        Button keep = a.ui.outline(L.t("Keep them", "Tienili"));
        body.addView(del, a.ui.top(14));
        body.addView(keep, a.ui.top(10));
        keep.setOnClickListener(v -> a.closeSheet());
        del.setOnClickListener(v -> {
            a.closeSheet();
            a.app.io.execute(() -> {
                int ok = 0;
                for (Uri u : uris) if (Media.deleteOriginal(a, u)) ok++;
                int deleted = ok;
                a.main.post(() -> a.toast(deleted == uris.size()
                    ? L.t("Originals deleted.", "Originali eliminati.")
                    : L.t(deleted + " of " + uris.size() + " deleted. Delete the others from the app that holds them.",
                        deleted + " su " + uris.size() + " eliminati. Elimina gli altri dall'app che li contiene.")));
            });
        });
    }

    // ------------------------------------------------------------------ .vault files from the other apps

    private void pickVault() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        a.launch(i, (code, data) -> {
            if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
            Uri uri = data.getData();
            a.app.io.execute(() -> {
                try {
                    Media.Picked p = Media.describe(a, uri);
                    if (p.size > SafeBackup.MAX_VAULT_EXPORT + 1024 * 1024) throw new VaultException("tooLarge", "too large");
                    byte[] raw;
                    try (InputStream in = a.getContentResolver().openInputStream(uri)) {
                        raw = SafeFile.toBytes(in);
                    }
                    String kind = SafeBackup.vaultKind(raw);
                    a.main.post(() -> vaultPassword(raw, kind, p.name));
                } catch (Throwable e) {
                    a.main.post(() -> a.toast(L.error(e)));
                }
            });
        });
    }

    private void vaultPassword(byte[] raw, String kind, String fileName) {
        Ui ui = ui();
        if ("core-lock".equals(kind)) {
            a.toast(L.t("Core Lock files open in the Vault Semplice app, with the recovery document.",
                "I file Core Lock si aprono nell'app Vault Semplice, con il documento di recupero."));
            return;
        }
        boolean pq = "post-quantum".equals(kind);
        if (!pq && !"password".equals(kind) && !"legacy-text".equals(kind)) {
            a.toast(L.t("This is not a Vault Semplice file (.vault).", "Questo non è un file Vault Semplice (.vault)."));
            return;
        }
        LinearLayout body = a.sheet(fileName, pq
            ? L.t("Encrypted for a public key (post-quantum). Choose your private key (.vspriv) and type its password.",
                "Cifrato per una chiave pubblica (post-quantum). Scegli la tua chiave privata (.vspriv) e scrivi la sua password.")
            : L.t("Type the password of this vault. Its content is then encrypted again inside the safe.",
                "Scrivi la password di questo vault. Il contenuto viene poi cifrato di nuovo dentro la cassaforte."));
        final String[] keyText = {null};
        TextView keyLabel = ui.small("");
        if (pq) {
            Button chooseKey = ui.outline(L.t("Choose the private key", "Scegli la chiave privata"));
            body.addView(chooseKey, ui.top(12));
            body.addView(keyLabel);
            chooseKey.setOnClickListener(v -> {
                Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
                i.addCategory(Intent.CATEGORY_OPENABLE);
                i.setType("*/*");
                a.launch(i, (code, data) -> {
                    if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
                    try (InputStream in = a.getContentResolver().openInputStream(data.getData())) {
                        byte[] k = SafeFile.toBytes(in);
                        if (k.length > 64 * 1024) throw new VaultException("badPrivateKey", "");
                        keyText[0] = new String(k, StandardCharsets.UTF_8);
                        keyLabel.setText(Media.describe(a, data.getData()).name);
                        keyLabel.setTextColor(ui.ok);
                    } catch (Exception e) {
                        a.toast(L.error(e));
                    }
                });
            });
        }
        EditText pw = a.passwordField(pq ? L.t("Private key password", "Password della chiave privata") : L.t("Vault password", "Password del vault"));
        body.addView(pw);
        TextView status = ui.status();
        body.addView(status);
        Button open = ui.primary(L.t("Open and keep in the safe", "Apri e tieni nella cassaforte"));
        body.addView(open, ui.top(14));
        open.setOnClickListener(v -> {
            String p = pw.getText().toString();
            if (pq && keyText[0] == null) {
                ui.setStatus(status, L.t("Choose the private key first.", "Prima scegli la chiave privata."), true);
                return;
            }
            if (p.isEmpty()) return;
            open.setEnabled(false);
            ui.setStatus(status, L.t("Opening…", "Apertura…"), false);
            a.app.cpu.execute(() -> {
                try {
                    VaultCrypto.DecryptedVault d = pq ? SafeBackup.openPq(raw, keyText[0], p) : SafeBackup.openVault(raw, p);
                    String mime = d.mimeType == null || d.mimeType.equals("application/octet-stream") ? SafeStore.guessMime(d.fileName) : d.mimeType;
                    SafeStore.Item details = new SafeStore.Item();
                    byte[] thumb = Media.thumbFromBytes(d.bytes, SafeStore.kindOf(mime, d.fileName), mime, details);
                    store().add(new java.io.ByteArrayInputStream(d.bytes), d.fileName, mime, details, thumb, null);
                    VaultKdf.wipe(d.bytes);
                    a.main.post(() -> {
                        a.closeSheet();
                        refresh();
                        a.toast(L.t("Added: ", "Aggiunto: ") + d.fileName);
                    });
                } catch (Throwable e) {
                    a.main.post(() -> {
                        open.setEnabled(true);
                        ui.setStatus(status, L.error(e), true);
                    });
                }
            });
        });
        if (!pq) a.showKeyboard(pw);
    }

    // ------------------------------------------------------------------ notes

    void showNote(SafeStore.Item existing) {
        Ui ui = ui();
        a.rerenderAction = () -> showNote(existing);
        LinearLayout col = ui.vertical();
        LinearLayout bar = ui.row();
        bar.setPadding(ui.dp(4), ui.dp(4), ui.dp(8), ui.dp(4));
        col.addView(bar, new LinearLayout.LayoutParams(-1, -2));
        EditText title = new EditText(a);
        title.setHint(L.t("Title", "Titolo"));
        title.setTextSize(24);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setTextColor(ui.text);
        title.setHintTextColor(ui.muted);
        title.setBackground(null);
        title.setSingleLine(true);
        title.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), ui.dp(4));
        col.addView(title, new LinearLayout.LayoutParams(-1, -2));
        TextView meta = ui.text(existing == null ? L.t("New note · encrypted when you leave this page", "Nuova nota · cifrata quando lasci la pagina")
            : L.t("Edited ", "Modificata ") + L.date(existing.modified), 13, ui.muted, false);
        meta.setPadding(ui.dp(24), 0, ui.dp(22), ui.dp(6));
        col.addView(meta);
        EditText text = new EditText(a);
        text.setHint(L.t("Write here", "Scrivi qui"));
        text.setTextSize(17);
        text.setTextColor(ui.text);
        text.setHintTextColor(ui.muted);
        text.setBackground(null);
        text.setGravity(Gravity.TOP);
        text.setLineSpacing(0, 1.2f);
        text.setPadding(ui.dp(22), ui.dp(8), ui.dp(22), ui.dp(40));
        text.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        android.widget.ScrollView sv = new android.widget.ScrollView(a);
        sv.setFillViewport(true);
        sv.addView(text, new FrameLayout.LayoutParams(-1, -2));
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1f));

        final String[] original = {"", ""};
        if (existing != null) {
            title.setText(existing.name);
            original[0] = existing.name;
            a.app.cpu.execute(() -> {
                try {
                    byte[] data = store().read(existing);
                    String all = new String(data, StandardCharsets.UTF_8);
                    VaultKdf.wipe(data);
                    String bodyText = noteBodyFull(all, existing.name);
                    a.main.post(() -> {
                        text.setText(bodyText);
                        original[1] = bodyText;
                    });
                } catch (Exception e) {
                    a.main.post(() -> a.toast(L.error(e)));
                }
            });
        }
        Runnable save = () -> {
            String t = title.getText().toString().trim();
            String b = text.getText().toString();
            if (existing == null && t.isEmpty() && b.trim().isEmpty()) {
                show();
                return;
            }
            if (existing != null && t.equals(original[0]) && b.equals(original[1])) {
                show();
                return;
            }
            String name = t.isEmpty() ? (b.trim().isEmpty() ? L.t("Note", "Nota") : firstLine(b)) : t;
            try {
                if (existing == null) {
                    saveNewNote(name, b);
                } else {
                    existing.name = SafeStore.cleanName(name);
                    store().replace(existing, noteBytes(existing.name, b));
                    Thumbs.forget(existing.id);
                }
                show();
            } catch (Exception e) {
                a.toast(L.error(e));
            }
        };
        bar.addView(a.iconButton(R.drawable.ic_back, ui.text, v -> save.run()));
        bar.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1f));
        if (existing != null) {
            bar.addView(a.iconButton(existing.fav ? R.drawable.ic_star : R.drawable.ic_star_border, existing.fav ? ui.star : ui.text, v -> {
                toggleFav(java.util.Collections.singletonList(existing));
                ((ImageView) v).setImageResource(existing.fav ? R.drawable.ic_star : R.drawable.ic_star_border);
                ((ImageView) v).setColorFilter(existing.fav ? ui.star : ui.text);
            }));
            bar.addView(a.iconButton(R.drawable.ic_more, ui.text, v -> details(existing, null)));
        }
        bar.addView(a.iconButton(R.drawable.ic_check, ui.accent, v -> save.run()));
        a.setScreen(col, save, false);
        if (existing == null) a.showKeyboard(title);
    }

    /** A note is stored as "title\nbody" (UTF-8), so a .vault export reads well in any app. */
    static byte[] noteBytes(String title, String body) {
        return (title + "\n" + body).getBytes(StandardCharsets.UTF_8);
    }

    static String noteBodyFull(String all, String title) {
        if (all.startsWith(title + "\n")) return all.substring(title.length() + 1);
        int nl = all.indexOf('\n');
        return nl >= 0 ? all.substring(nl + 1) : all;
    }

    private void saveNewNote(String name, String body) {
        try {
            String clean = SafeStore.cleanName(name);
            store().addBytes(noteBytes(clean, body), clean, NOTE_MIME, null);
        } catch (Exception e) {
            a.toast(L.error(e));
        }
    }

    // ------------------------------------------------------------------ item actions (also used by the viewer)

    void details(SafeStore.Item it, Runnable afterChange) {
        Ui ui = ui();
        LinearLayout body = a.sheet(it.name, null);
        LinearLayout info = ui.vertical();
        info.setPadding(ui.dp(14), ui.dp(12), ui.dp(14), ui.dp(12));
        info.setBackground(ui.shape(ui.field, 0, 0, 16));
        infoRow(info, L.t("Type", "Tipo"), L.kindName(it.kind) + (it.extension().isEmpty() ? "" : " · " + it.extension()));
        infoRow(info, L.t("Size", "Dimensione"), L.size(it.size));
        if (it.width > 0) infoRow(info, L.t("Resolution", "Risoluzione"), it.width + " × " + it.height);
        if (it.duration > 0) infoRow(info, L.t("Length", "Durata"), L.duration(it.duration));
        infoRow(info, L.t("Added", "Aggiunto"), L.date(it.added));
        infoRow(info, L.t("Encryption", "Cifratura"), L.t("AES-256-GCM, own key, 256 KB blocks", "AES-256-GCM, chiave propria, blocchi da 256 KB"));
        body.addView(info, ui.top(8));
        int c = ui.accent;
        Runnable changed = () -> {
            refresh();
            if (afterChange != null) afterChange.run();
        };
        if (!SafeStore.NOTE.equals(it.kind)) {
            body.addView(a.sheetAction(R.drawable.ic_edit, L.t("Rename", "Rinomina"), null, c, () -> rename(it, changed)));
        }
        body.addView(a.sheetAction(it.fav ? R.drawable.ic_star : R.drawable.ic_star_border,
            it.fav ? L.t("Remove from favorites", "Togli dai preferiti") : L.t("Add to favorites", "Aggiungi ai preferiti"), null, c, () -> {
                a.closeSheet();
                toggleFav(java.util.Collections.singletonList(it));
                changed.run();
            }));
        body.addView(a.sheetAction(R.drawable.ic_lock, L.t("Export as .vault", "Esporta come .vault"),
            L.t("With a password, opens in every Vault Semplice app", "Con una password, si apre in tutte le app Vault Semplice"), c, () -> exportVault(it)));
        body.addView(a.sheetAction(R.drawable.ic_key, L.t("Encrypt for a public key", "Cifra per una chiave pubblica"),
            L.t("Post-quantum, for a .vspub of a contact", "Post-quantum, per la .vspub di un contatto"), c, () -> exportForKey(it)));
        body.addView(a.sheetAction(R.drawable.ic_export, L.t("Save a copy outside", "Salva una copia fuori"),
            L.t("Not encrypted: readable by anyone", "Non cifrata: leggibile da chiunque"), c, () -> {
                a.closeSheet();
                exportCopies(java.util.Collections.singletonList(it));
            }));
        body.addView(a.sheetAction(R.drawable.ic_open, L.t("Open with another app", "Apri con un'altra app"),
            L.t("A temporary copy, deleted when the safe locks", "Una copia temporanea, cancellata quando la cassaforte si blocca"), c, () -> {
                a.closeSheet();
                openWith(it);
            }));
        body.addView(a.sheetAction(R.drawable.ic_share, L.t("Share", "Condividi"), null, c, () -> {
            a.closeSheet();
            share(java.util.Collections.singletonList(it));
        }));
        body.addView(a.sheetAction(R.drawable.ic_delete, L.t("Delete", "Elimina"), null, ui.danger, () -> {
            a.closeSheet();
            confirmDelete(java.util.Collections.singletonList(it));
        }));
    }

    private void infoRow(LinearLayout box, String label, String value) {
        Ui ui = ui();
        LinearLayout row = ui.row();
        row.setPadding(0, ui.dp(4), 0, ui.dp(4));
        row.setGravity(Gravity.TOP);
        TextView l = ui.text(label, 14, ui.muted, false);
        row.addView(l, new LinearLayout.LayoutParams(ui.dp(110), -2));
        TextView v = ui.text(value, 14, ui.text, false);
        row.addView(v, new LinearLayout.LayoutParams(0, -2, 1f));
        box.addView(row);
    }

    private void rename(SafeStore.Item it, Runnable changed) {
        LinearLayout body = a.sheet(L.t("Rename", "Rinomina"), null);
        EditText f = ui().field(L.t("Name", "Nome"), false, false);
        f.setText(it.name);
        int dot = it.name.lastIndexOf('.');
        body.addView(f);
        Button ok = ui().primary(L.t("Save", "Salva"));
        body.addView(ok, ui().top(14));
        ok.setOnClickListener(v -> {
            String n = f.getText().toString().trim();
            if (n.isEmpty()) return;
            try {
                store().rename(it, n);
                a.closeSheet();
                changed.run();
            } catch (Exception e) {
                a.toast(L.error(e));
            }
        });
        f.requestFocus();
        f.setSelection(0, dot > 0 ? dot : it.name.length());
        a.showKeyboard(f);
    }

    void toggleFav(List<SafeStore.Item> items) {
        if (items.isEmpty()) return;
        boolean allFav = true;
        for (SafeStore.Item it : items) allFav &= it.fav;
        for (SafeStore.Item it : items) it.fav = !allFav;
        try {
            store().update(items.get(0));
        } catch (Exception e) {
            a.toast(L.error(e));
        }
        if (selecting) endSelection();
        refresh();
    }

    void confirmDelete(List<SafeStore.Item> items) {
        if (items.isEmpty()) return;
        LinearLayout body = a.sheet(items.size() == 1 ? L.t("Delete this item?", "Eliminare questo elemento?")
            : L.t("Delete " + items.size() + " items?", "Eliminare " + items.size() + " elementi?"),
            L.t("It is removed from the safe for good. Backups made before still contain it.",
                "Viene tolto dalla cassaforte per sempre. I backup fatti prima lo contengono ancora."));
        Button del = ui().dangerButton(L.t("Delete", "Elimina"));
        Button cancel = ui().outline(L.t("Cancel", "Annulla"));
        body.addView(del, ui().top(14));
        body.addView(cancel, ui().top(10));
        cancel.setOnClickListener(v -> a.closeSheet());
        del.setOnClickListener(v -> {
            try {
                store().delete(items);
                for (SafeStore.Item it : items) Thumbs.forget(it.id);
            } catch (Exception e) {
                a.toast(L.error(e));
            }
            a.closeSheet();
            if (selecting) endSelection();
            if (a.viewer.isOpen()) a.viewer.onDeleted(items);
            else refresh();
            a.toast(L.t("Deleted.", "Eliminato."));
        });
    }

    /** Plaintext copies: one file with "Save as", several into a chosen folder. */
    void exportCopies(List<SafeStore.Item> items) {
        if (items.isEmpty()) return;
        if (items.size() == 1) {
            SafeStore.Item it = items.get(0);
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType(SafeStore.NOTE.equals(it.kind) ? "text/plain" : saveMime(it.name, it.mime));
            i.putExtra(Intent.EXTRA_TITLE, SafeStore.NOTE.equals(it.kind) ? it.name + ".txt" : it.name);
            a.launch(i, (code, data) -> {
                if (code == Activity.RESULT_OK && data != null && data.getData() != null) writeOut(items, data.getData(), false);
            });
            return;
        }
        a.launch(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), (code, data) -> {
            if (code == Activity.RESULT_OK && data != null && data.getData() != null) writeOut(items, data.getData(), true);
        });
    }

    /** Android adds an extension when the type does not match the name: then the generic type keeps the name as it is. */
    static String saveMime(String name, String mime) {
        String type = mime == null || mime.isEmpty() ? "application/octet-stream" : mime;
        int dot = name.lastIndexOf('.');
        if (dot <= 0 || dot == name.length() - 1) return type;
        String known = android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substring(dot + 1).toLowerCase(java.util.Locale.ROOT));
        return type.equals(known) ? type : "application/octet-stream";
    }

    private void writeOut(List<SafeStore.Item> items, Uri target, boolean folder) {
        MainActivity.Busy busy = a.new Busy(L.t("Saving copies", "Salvataggio copie"), true);
        a.app.io.execute(() -> {
            int ok = 0;
            String failure = null;
            for (int k = 0; k < items.size() && !busy.cancelled; k++) {
                SafeStore.Item it = items.get(k);
                busy.set(it.name, k * 1000L / items.size());
                try {
                    Uri dest = target;
                    if (folder) {
                        Uri parent = DocumentsContract.buildDocumentUriUsingTree(target, DocumentsContract.getTreeDocumentId(target));
                        String n = SafeStore.NOTE.equals(it.kind) ? it.name + ".txt" : it.name;
                        dest = DocumentsContract.createDocument(a.getContentResolver(), parent, SafeStore.NOTE.equals(it.kind) ? "text/plain" : saveMime(it.name, it.mime), n);
                    }
                    try (OutputStream out = a.getContentResolver().openOutputStream(dest, "wt"); SafeFile.Reader r = store().reader(it)) {
                        r.copyTo(out, w -> !busy.cancelled);
                    }
                    ok++;
                } catch (Throwable e) {
                    failure = it.name + ": " + L.error(e);
                }
            }
            int count = ok;
            String fail = failure;
            busy.done();
            a.main.post(() -> {
                if (selecting) endSelection();
                a.toast(fail != null ? fail : L.t(L.items(count) + " saved outside the safe.", L.items(count) + " salvati fuori dalla cassaforte."));
            });
        });
    }

    /** Temporary plaintext copy for another app (cache/out, deleted at every lock). */
    private Uri tempCopy(SafeStore.Item it) throws Exception {
        File dir = new File(a.app.outDir(), SafeStore.newId());
        dir.mkdirs();
        File f = new File(dir, SafeStore.NOTE.equals(it.kind) ? it.name + ".txt" : it.name);
        try (OutputStream out = new FileOutputStream(f); SafeFile.Reader r = store().reader(it)) {
            r.copyTo(out, null);
        }
        return OutProvider.uriFor(f, a.getCacheDir());
    }

    void share(List<SafeStore.Item> items) {
        if (items.isEmpty()) return;
        MainActivity.Busy busy = a.new Busy(L.t("Preparing", "Preparazione"), false);
        a.app.io.execute(() -> {
            try {
                ArrayList<Uri> uris = new ArrayList<>();
                for (SafeStore.Item it : items) uris.add(tempCopy(it));
                busy.done();
                a.main.post(() -> {
                    Intent i;
                    if (uris.size() == 1) {
                        i = new Intent(Intent.ACTION_SEND);
                        i.putExtra(Intent.EXTRA_STREAM, uris.get(0));
                        i.setType(SafeStore.NOTE.equals(items.get(0).kind) ? "text/plain" : items.get(0).mime);
                        i.setClipData(ClipData.newRawUri("", uris.get(0)));
                    } else {
                        i = new Intent(Intent.ACTION_SEND_MULTIPLE);
                        i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris);
                        i.setType("*/*");
                        ClipData clip = ClipData.newRawUri("", uris.get(0));
                        for (int k = 1; k < uris.size(); k++) clip.addItem(new ClipData.Item(uris.get(k)));
                        i.setClipData(clip);
                    }
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    if (selecting) endSelection();
                    a.app.expectingReturn = true;
                    a.startActivity(Intent.createChooser(i, L.t("Share", "Condividi")));
                });
            } catch (Throwable e) {
                busy.done();
                a.main.post(() -> a.toast(L.error(e)));
            }
        });
    }

    void openWith(SafeStore.Item it) {
        a.app.io.execute(() -> {
            try {
                Uri u = tempCopy(it);
                a.main.post(() -> {
                    Intent i = new Intent(Intent.ACTION_VIEW);
                    i.setDataAndType(u, SafeStore.NOTE.equals(it.kind) ? "text/plain" : it.mime);
                    i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    a.app.expectingReturn = true;
                    try {
                        a.startActivity(Intent.createChooser(i, L.t("Open with", "Apri con")));
                    } catch (Exception e) {
                        a.app.expectingReturn = false;
                        a.toast(L.t("No app on this phone opens this file.", "Nessuna app del telefono apre questo file."));
                    }
                });
            } catch (Throwable e) {
                a.main.post(() -> a.toast(L.error(e)));
            }
        });
    }

    private void exportVault(SafeStore.Item it) {
        Ui ui = ui();
        if (it.size > SafeBackup.MAX_VAULT_EXPORT) {
            a.toast(L.error(new VaultException("tooLarge", "")));
            return;
        }
        LinearLayout body = a.sheet(L.t("Export as .vault", "Esporta come .vault"),
            L.t("Format 4 with Argon2id: it opens on vaultsemplice.com, in the CLI and in the Windows, macOS, Linux and Android apps.",
                "Formato 4 con Argon2id: si apre su vaultsemplice.com, nella CLI e nelle app Windows, macOS, Linux e Android."));
        EditText pw = a.passwordField(L.t("Password for this file (at least 10 characters)", "Password per questo file (almeno 10 caratteri)"));
        EditText again = a.passwordField(L.t("Repeat the password", "Ripeti la password"));
        body.addView(pw);
        body.addView(again);
        final String[] level = {"standard"};
        TextView lvl = ui.text(L.t("Protection level", "Livello di protezione"), 14, ui.muted, true);
        lvl.setPadding(ui.dp(2), ui.dp(14), 0, ui.dp(6));
        body.addView(lvl);
        body.addView(ui.choiceBar(new String[] {L.t("Standard", "Standard"), L.t("High", "Alta"), L.t("Maximum", "Massima")}, 0,
            i -> level[0] = i == 0 ? "standard" : i == 1 ? "high" : "maximum"));
        TextView status = ui.status();
        body.addView(status);
        Button go = ui.primary(L.t("Create the .vault file", "Crea il file .vault"));
        body.addView(go, ui.top(14));
        go.setOnClickListener(v -> {
            String p = pw.getText().toString();
            if (p.codePointCount(0, p.length()) < 10) {
                ui.setStatus(status, L.t("The password needs at least 10 characters.", "La password deve avere almeno 10 caratteri."), true);
                return;
            }
            if (!p.equals(again.getText().toString())) {
                ui.setStatus(status, L.t("The two passwords are different.", "Le due password non coincidono."), true);
                return;
            }
            a.closeSheet();
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_TITLE, baseName(it) + ".vault");
            a.launch(i, (code, data) -> {
                if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
                writeVault(data.getData(), () -> SafeBackup.exportVault(store(), it, p, level[0]));
            });
        });
        a.showKeyboard(pw);
    }

    private void exportForKey(SafeStore.Item it) {
        a.closeSheet();
        if (it.size > SafeBackup.MAX_VAULT_EXPORT) {
            a.toast(L.error(new VaultException("tooLarge", "")));
            return;
        }
        a.toast(L.t("Choose the public key (.vspub) of the person who will open it.", "Scegli la chiave pubblica (.vspub) di chi lo aprirà."));
        Intent pickKey = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        pickKey.addCategory(Intent.CATEGORY_OPENABLE);
        pickKey.setType("*/*");
        a.launch(pickKey, (code, data) -> {
            if (code != Activity.RESULT_OK || data == null || data.getData() == null) return;
            String keyText;
            try (InputStream in = a.getContentResolver().openInputStream(data.getData())) {
                byte[] k = SafeFile.toBytes(in);
                if (k.length > 64 * 1024) throw new VaultException("badPublicKey", "");
                keyText = new String(k, StandardCharsets.UTF_8);
                PqCrypto.importPublicKey(keyText);
            } catch (Exception e) {
                a.toast(e instanceof VaultException ? L.error(e) : L.error(new VaultException("badPublicKey", "")));
                return;
            }
            Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT);
            i.addCategory(Intent.CATEGORY_OPENABLE);
            i.setType("application/octet-stream");
            i.putExtra(Intent.EXTRA_TITLE, baseName(it) + ".vault");
            a.launch(i, (c2, d2) -> {
                if (c2 != Activity.RESULT_OK || d2 == null || d2.getData() == null) return;
                writeVault(d2.getData(), () -> SafeBackup.exportForKey(store(), it, keyText));
            });
        });
    }

    interface Maker {
        byte[] make() throws Exception;
    }

    private void writeVault(Uri dest, Maker maker) {
        MainActivity.Busy busy = a.new Busy(L.t("Encrypting", "Cifratura in corso"), false);
        a.app.io.execute(() -> {
            try {
                byte[] vault = maker.make();
                try (OutputStream out = a.getContentResolver().openOutputStream(dest, "wt")) {
                    out.write(vault);
                }
                busy.done();
                a.main.post(() -> a.toast(L.t(".vault file saved.", "File .vault salvato.")));
            } catch (Throwable e) {
                busy.done();
                a.main.post(() -> a.toast(L.error(e)));
            }
        });
    }

    static String baseName(SafeStore.Item it) {
        int dot = it.name.lastIndexOf('.');
        return dot > 0 ? it.name.substring(0, dot) : it.name;
    }

    // ------------------------------------------------------------------ failed attempts

    /** After an unlock: tells about wrong attempts made since the last time. */
    void reportFailedAttempts() {
        Keyring k = store().keyring;
        JSONArray log = k.failLog();
        long seen = k.lastSeenLog();
        List<JSONObject> fresh = new ArrayList<>();
        for (int i = 0; i < log.length(); i++) {
            JSONObject e = log.optJSONObject(i);
            if (e != null && e.optLong("t") > seen) fresh.add(e);
        }
        try {
            k.markLogSeen(System.currentTimeMillis());
            store().saveKeyring();
        } catch (Exception ignored) {
        }
        if (fresh.isEmpty()) return;
        Ui ui = ui();
        LinearLayout body = a.sheet(fresh.size() == 1 ? L.t("1 wrong attempt", "1 tentativo sbagliato")
            : fresh.size() + " " + L.t("wrong attempts", "tentativi sbagliati"),
            L.t("Someone tried to open the safe since your last visit.", "Qualcuno ha provato ad aprire la cassaforte dalla tua ultima visita."));
        for (int i = fresh.size() - 1; i >= 0 && i >= fresh.size() - 6; i--) {
            JSONObject e = fresh.get(i);
            body.addView(ui.text(L.date(e.optLong("t")) + " · " + Settings.methodName(e.optString("m")), 15, ui.text, false), ui.top(8));
        }
        Button ok = ui.primary(L.t("OK", "Ho capito"));
        ok.setOnClickListener(v -> a.closeSheet());
        body.addView(ok, ui.top(18));
    }
}
