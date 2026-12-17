package com.vaultsemplice.safe;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.SurfaceTexture;
import android.graphics.Typeface;
import android.graphics.pdf.PdfRenderer;
import android.media.AudioAttributes;
import android.media.ExifInterface;
import android.media.MediaPlayer;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Full screen viewer. Photos are decrypted in memory, videos and music are read chunk by chunk
 * straight from the encrypted file, PDFs go into an anonymous memory file. Nothing is written in clear.
 */
final class Viewer {
    private final MainActivity a;
    private List<SafeStore.Item> list = new ArrayList<>();
    private int index;
    private boolean open;
    private int generation;

    private FrameLayout screen;
    private FrameLayout stage;
    private LinearLayout top;
    private View bottom;
    private boolean barsShown = true;

    private MediaPlayer player;
    private SafeFile.Reader mediaReader;
    private PdfRenderer pdf;
    private ParcelFileDescriptor pdfFd;
    private ExecutorService pdfThread;
    private Runnable ticker;

    Viewer(MainActivity a) {
        this.a = a;
    }

    boolean isOpen() {
        return open;
    }

    void open(List<SafeStore.Item> items, int at) {
        list = items;
        index = at;
        open = true;
        barsShown = true;
        show();
    }

    private void close() {
        leave();
        a.home.show();
    }

    /** Leaves the viewer (also when the safe locks or another screen opens). */
    void leave() {
        if (!open) return;
        release();
        open = false;
        barsShown = true;
    }

    void onDeleted(List<SafeStore.Item> removed) {
        List<String> ids = new ArrayList<>();
        for (SafeStore.Item it : removed) ids.add(it.id);
        List<SafeStore.Item> keep = new ArrayList<>();
        for (SafeStore.Item it : list) if (!ids.contains(it.id)) keep.add(it);
        list = keep;
        if (list.isEmpty()) {
            close();
            return;
        }
        index = Math.min(index, list.size() - 1);
        show();
    }

    private SafeStore.Item current() {
        return list.get(index);
    }

    private void go(int dir) {
        int next = index + dir;
        if (next < 0 || next >= list.size()) return;
        index = next;
        show();
        stage.setTranslationX(dir * a.ui.dp(40));
        stage.setAlpha(0.4f);
        stage.animate().translationX(0).alpha(1f).setDuration(220).start();
    }

    // ------------------------------------------------------------------ screen

    private void show() {
        release();
        int gen = ++generation;
        a.rerenderAction = this::show;
        Ui ui = a.ui;
        SafeStore.Item it = current();
        boolean media = SafeStore.PHOTO.equals(it.kind) || SafeStore.VIDEO.equals(it.kind) || SafeStore.AUDIO.equals(it.kind);
        int bg = media ? Color.BLACK : ui.bg;
        int fg = media ? Color.WHITE : ui.text;

        screen = new FrameLayout(a);
        screen.setBackgroundColor(bg);
        stage = new FrameLayout(a);
        screen.addView(stage, new FrameLayout.LayoutParams(-1, -1));

        top = ui.row();
        top.setPadding(ui.dp(4), a.bars.top + ui.dp(4), ui.dp(4), ui.dp(6));
        top.setBackgroundColor(media ? Color.argb(120, 0, 0, 0) : ui.bg);
        top.addView(a.iconButton(R.drawable.ic_back, fg, v -> close()));
        LinearLayout labels = ui.vertical();
        TextView name = ui.text(it.name, 16, fg, true);
        name.setSingleLine(true);
        name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        labels.addView(name);
        TextView sub = ui.text((index + 1) + " / " + list.size() + " · " + L.size(it.size), 12,
            media ? Color.argb(190, 255, 255, 255) : ui.muted, false);
        labels.addView(sub);
        top.addView(labels, new LinearLayout.LayoutParams(0, -2, 1f));
        top.addView(a.iconButton(it.fav ? R.drawable.ic_star : R.drawable.ic_star_border, it.fav ? ui.star : fg, v -> {
            a.home.toggleFav(java.util.Collections.singletonList(it));
            ((ImageView) v).setImageResource(it.fav ? R.drawable.ic_star : R.drawable.ic_star_border);
            ((ImageView) v).setColorFilter(it.fav ? ui.star : fg);
        }));
        top.addView(a.iconButton(R.drawable.ic_share, fg, v -> a.home.share(java.util.Collections.singletonList(it))));
        top.addView(a.iconButton(R.drawable.ic_more, fg, v -> a.home.details(it, () -> {
            if (open) show();
        })));
        screen.addView(top, new FrameLayout.LayoutParams(-1, -2, Gravity.TOP));

        a.setScreen(screen, this::close, true);
        a.setBarsLight(!media && !ui.dark);

        if (SafeStore.PHOTO.equals(it.kind)) showPhoto(it, gen);
        else if (SafeStore.VIDEO.equals(it.kind)) showMedia(it, gen, true);
        else if (SafeStore.AUDIO.equals(it.kind)) showMedia(it, gen, false);
        else if ("application/pdf".equals(it.mime)) showPdf(it, gen);
        else if (isText(it)) showText(it, gen);
        else showOther(it);
        if (!barsShown) setBars(false);
    }

    private static boolean isText(SafeStore.Item it) {
        String m = it.mime == null ? "" : it.mime;
        return (m.startsWith("text/") || m.equals("application/json") || m.equals("application/xml")) && it.size <= 4L * 1024 * 1024;
    }

    private void toggleBars() {
        setBars(!barsShown);
    }

    private void setBars(boolean on) {
        barsShown = on;
        for (View v : new View[] {top, bottom}) {
            if (v == null) continue;
            v.animate().alpha(on ? 1f : 0f).setDuration(180).withEndAction(() -> v.setVisibility(on ? View.VISIBLE : View.INVISIBLE)).start();
            if (on) v.setVisibility(View.VISIBLE);
        }
        android.view.WindowInsetsController c = a.getWindow().getInsetsController();
        if (c != null) {
            if (on) c.show(android.view.WindowInsets.Type.systemBars());
            else {
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
                c.hide(android.view.WindowInsets.Type.systemBars());
            }
        }
    }

    private ProgressBar spinner() {
        ProgressBar p = new ProgressBar(a);
        p.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(a.ui.accent));
        stage.addView(p, new FrameLayout.LayoutParams(a.ui.dp(44), a.ui.dp(44), Gravity.CENTER));
        return p;
    }

    /** Horizontal swipes on anything that is not a photo. */
    private void swipeable(View v) {
        GestureDetector g = new GestureDetector(a, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                toggleBars();
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float vx, float vy) {
                if (e1 == null) return false;
                float dx = e2.getX() - e1.getX();
                if (Math.abs(dx) > Math.abs(e2.getY() - e1.getY()) * 1.4f && Math.abs(vx) > 700) {
                    go(dx < 0 ? 1 : -1);
                    return true;
                }
                return false;
            }
        });
        v.setOnTouchListener((view, e) -> g.onTouchEvent(e));
    }

    // ------------------------------------------------------------------ photo

    private void showPhoto(SafeStore.Item it, int gen) {
        ZoomImageView img = new ZoomImageView(a);
        stage.addView(img, new FrameLayout.LayoutParams(-1, -1));
        img.listener = new ZoomImageView.Listener() {
            @Override
            public void onTap() {
                toggleBars();
            }

            @Override
            public void onSwipe(int direction) {
                go(direction);
            }

            @Override
            public void onSwipeDown() {
                close();
            }
        };
        // the preview first (already in memory), then the full photo
        Thumbs.load(it, img, b -> {
            if (b != null && img.getDrawable() == null) img.setPhoto(b);
        });
        ProgressBar spin = spinner();
        int maxSide = Math.min(4096, Math.max(a.getResources().getDisplayMetrics().widthPixels,
            a.getResources().getDisplayMetrics().heightPixels) * 2);
        a.app.cpu.execute(() -> {
            Bitmap result = null;
            String error = null;
            try {
                byte[] data = a.store.read(it);
                BitmapFactory.Options o = new BitmapFactory.Options();
                o.inJustDecodeBounds = true;
                BitmapFactory.decodeByteArray(data, 0, data.length, o);
                o.inJustDecodeBounds = false;
                o.inSampleSize = 1;
                while (o.outWidth / o.inSampleSize > maxSide || o.outHeight / o.inSampleSize > maxSide) o.inSampleSize *= 2;
                Bitmap b = BitmapFactory.decodeByteArray(data, 0, data.length, o);
                int rotation = 0;
                try {
                    rotation = Media.exifRotation(new ExifInterface(new java.io.ByteArrayInputStream(data)));
                } catch (Exception ignored) {
                }
                VaultKdf.wipe(data);
                if (b == null) error = L.t("This image format cannot be shown here.", "Questo formato di immagine non si può mostrare qui.");
                else result = Media.rotate(b, rotation);
            } catch (Throwable e) {
                error = L.error(e);
            }
            Bitmap shownBitmap = result;
            String err = error;
            a.main.post(() -> {
                if (gen != generation) return;
                stage.removeView(spin);
                if (shownBitmap != null) img.setPhoto(shownBitmap);
                else if (err != null) a.toast(err);
            });
        });
    }

    // ------------------------------------------------------------------ video and music

    private void showMedia(SafeStore.Item it, int gen, boolean video) {
        Ui ui = a.ui;
        TextureView tv = null;
        if (video) {
            tv = new TextureView(a);
            stage.addView(tv, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
            swipeable(tv);
        } else {
            LinearLayout box = ui.vertical();
            box.setGravity(Gravity.CENTER);
            box.setPadding(ui.dp(40), 0, ui.dp(40), ui.dp(80));
            ImageView art = new ImageView(a);
            art.setScaleType(ImageView.ScaleType.CENTER_CROP);
            art.setBackground(ui.shape(Color.rgb(30, 33, 52), 0, 0, 24));
            art.setClipToOutline(true);
            int side = Math.min(ui.dp(260), a.getResources().getDisplayMetrics().widthPixels - ui.dp(100));
            box.addView(art, new LinearLayout.LayoutParams(side, side));
            art.setImageResource(R.drawable.ic_audio);
            art.setColorFilter(Color.argb(160, 255, 255, 255));
            art.setPadding(side / 4, side / 4, side / 4, side / 4);
            Thumbs.load(it, art, b -> {
                if (b != null) {
                    art.setColorFilter(null);
                    art.setPadding(0, 0, 0, 0);
                    art.setImageBitmap(b);
                }
            });
            TextView t = ui.text(Home.baseName(it), 20, Color.WHITE, true);
            t.setGravity(Gravity.CENTER);
            t.setPadding(0, ui.dp(24), 0, 0);
            box.addView(t, new LinearLayout.LayoutParams(-1, -2));
            stage.addView(box, new FrameLayout.LayoutParams(-1, -1));
            swipeable(box);
        }

        // controls
        LinearLayout controls = ui.vertical();
        controls.setPadding(ui.dp(18), ui.dp(10), ui.dp(18), a.bars.bottom + ui.dp(14));
        controls.setBackgroundColor(Color.argb(120, 0, 0, 0));
        SeekBar seek = new SeekBar(a);
        seek.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
        seek.setThumbTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        controls.addView(seek, new LinearLayout.LayoutParams(-1, -2));
        LinearLayout row = ui.row();
        TextView time = ui.text("0:00", 13, Color.WHITE, false);
        row.addView(time, new LinearLayout.LayoutParams(0, -2, 1f));
        ImageView play = new ImageView(a);
        play.setImageResource(R.drawable.ic_pause);
        play.setColorFilter(Color.BLACK);
        int p = ui.dp(13);
        play.setPadding(p, p, p, p);
        play.setBackground(ui.ripple(ui.circle(Color.WHITE), 28));
        row.addView(play, new LinearLayout.LayoutParams(ui.dp(56), ui.dp(56)));
        TextView total = ui.text(it.duration > 0 ? L.duration(it.duration) : "", 13, Color.WHITE, false);
        total.setGravity(Gravity.END);
        row.addView(total, new LinearLayout.LayoutParams(0, -2, 1f));
        controls.addView(row, new LinearLayout.LayoutParams(-1, -2));
        bottom = controls;
        screen.addView(controls, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        ProgressBar spin = spinner();

        MediaPlayer mp = new MediaPlayer();
        player = mp;
        mp.setAudioAttributes(new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(video ? AudioAttributes.CONTENT_TYPE_MOVIE : AudioAttributes.CONTENT_TYPE_MUSIC).build());
        try {
            mediaReader = a.store.reader(it);
            mp.setDataSource(new Media.SafeSource(mediaReader));
        } catch (Exception e) {
            a.toast(L.error(e));
            return;
        }
        final TextureView texture = tv;
        Runnable prepare = () -> {
            try {
                mp.prepareAsync();
            } catch (Exception e) {
                a.toast(L.error(e));
            }
        };
        if (texture != null) {
            texture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
                @Override
                public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
                    if (player != mp) return;
                    mp.setSurface(new Surface(st));
                    prepare.run();
                }

                @Override
                public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
                    fitVideo(texture, mp);
                }

                @Override
                public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
                    return true;
                }

                @Override
                public void onSurfaceTextureUpdated(SurfaceTexture st) {
                }
            });
        } else {
            prepare.run();
        }
        mp.setOnPreparedListener(m -> {
            if (gen != generation) return;
            stage.removeView(spin);
            seek.setMax(m.getDuration());
            total.setText(L.duration(m.getDuration()));
            if (texture != null) fitVideo(texture, m);
            m.start();
            tick(seek, time);
        });
        mp.setOnVideoSizeChangedListener((m, w, h) -> {
            if (texture != null) fitVideo(texture, m);
        });
        mp.setOnCompletionListener(m -> {
            play.setImageResource(R.drawable.ic_play);
            setBars(true);
        });
        mp.setOnErrorListener((m, what, extra) -> {
            if (gen == generation) {
                stage.removeView(spin);
                a.toast(L.t("This file cannot be played here. Try \"Open with another app\".",
                    "Questo file non si può riprodurre qui. Prova \"Apri con un'altra app\"."));
            }
            return true;
        });
        play.setOnClickListener(v -> {
            if (player == null) return;
            try {
                if (mp.isPlaying()) {
                    mp.pause();
                    play.setImageResource(R.drawable.ic_play);
                } else {
                    mp.start();
                    play.setImageResource(R.drawable.ic_pause);
                    tick(seek, time);
                }
            } catch (IllegalStateException ignored) {
            }
        });
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int v, boolean fromUser) {
                if (fromUser) time.setText(L.duration(v));
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                try {
                    mp.seekTo(s.getProgress(), MediaPlayer.SEEK_CLOSEST);
                } catch (IllegalStateException ignored) {
                }
            }
        });
        if (video) a.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    private void fitVideo(TextureView tv, MediaPlayer mp) {
        int vw;
        int vh;
        try {
            vw = mp.getVideoWidth();
            vh = mp.getVideoHeight();
        } catch (IllegalStateException e) {
            return;
        }
        if (vw == 0 || vh == 0 || stage.getWidth() == 0) return;
        float scale = Math.min((float) stage.getWidth() / vw, (float) stage.getHeight() / vh);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(Math.round(vw * scale), Math.round(vh * scale), Gravity.CENTER);
        tv.setLayoutParams(lp);
    }

    private void tick(SeekBar seek, TextView time) {
        if (ticker != null) a.main.removeCallbacks(ticker);
        ticker = new Runnable() {
            @Override
            public void run() {
                MediaPlayer mp = player;
                if (mp == null) return;
                try {
                    if (!seek.isPressed()) {
                        int pos = mp.getCurrentPosition();
                        seek.setProgress(pos);
                        time.setText(L.duration(pos));
                    }
                    if (mp.isPlaying()) a.main.postDelayed(this, 250);
                } catch (IllegalStateException ignored) {
                }
            }
        };
        a.main.post(ticker);
    }

    void pause() {
        MediaPlayer mp = player;
        if (mp != null) {
            try {
                if (mp.isPlaying()) mp.pause();
            } catch (IllegalStateException ignored) {
            }
        }
    }

    // ------------------------------------------------------------------ PDF

    private void showPdf(SafeStore.Item it, int gen) {
        Ui ui = a.ui;
        stage.setPadding(0, a.bars.top + ui.dp(58), 0, 0);
        stage.setBackgroundColor(ui.dark ? Color.rgb(20, 22, 34) : Color.rgb(226, 229, 238));
        ProgressBar spin = spinner();
        TextView pageLabel = ui.text("", 13, Color.WHITE, true);
        pageLabel.setPadding(ui.dp(12), ui.dp(6), ui.dp(12), ui.dp(6));
        pageLabel.setBackground(ui.shape(Color.argb(160, 0, 0, 0), 0, 0, 14));
        FrameLayout.LayoutParams pl = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        pl.bottomMargin = a.bars.bottom + ui.dp(18);
        screen.addView(pageLabel, pl);
        pageLabel.setVisibility(View.GONE);
        pdfThread = Executors.newSingleThreadExecutor();
        ExecutorService thread = pdfThread;
        thread.execute(() -> {
            try {
                byte[] data = a.store.read(it);
                ParcelFileDescriptor fd = Media.memoryFile(data, "pdf");
                VaultKdf.wipe(data);
                PdfRenderer r = new PdfRenderer(fd);
                a.main.post(() -> {
                    if (gen != generation) {
                        thread.execute(() -> {
                            r.close();
                            try {
                                fd.close();
                            } catch (Exception ignored) {
                            }
                        });
                        return;
                    }
                    pdf = r;
                    pdfFd = fd;
                    stage.removeView(spin);
                    buildPdfList(r, thread, pageLabel, gen);
                });
            } catch (Throwable e) {
                a.main.post(() -> {
                    if (gen != generation) return;
                    stage.removeView(spin);
                    a.toast(L.t("This PDF cannot be shown here (it may be protected). Try \"Open with another app\".",
                        "Questo PDF non si può mostrare qui (forse è protetto). Prova \"Apri con un'altra app\"."));
                    showOther(it);
                });
            }
        });
    }

    private void buildPdfList(PdfRenderer r, ExecutorService thread, TextView pageLabel, int gen) {
        int count = r.getPageCount();
        int width = a.getResources().getDisplayMetrics().widthPixels - a.ui.dp(16);
        float[] ratio = new float[count];
        Bitmap[] cache = new Bitmap[count];
        ListView lv = new ListView(a);
        lv.setDivider(null);
        lv.setPadding(a.ui.dp(8), a.ui.dp(4), a.ui.dp(8), a.bars.bottom + a.ui.dp(60));
        lv.setClipToPadding(false);
        lv.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        BaseAdapter adapter = new BaseAdapter() {
            @Override
            public int getCount() {
                return count;
            }

            @Override
            public Object getItem(int p) {
                return p;
            }

            @Override
            public long getItemId(int p) {
                return p;
            }

            @Override
            public View getView(int p, View convert, ViewGroup parent) {
                ImageView iv = convert instanceof ImageView ? (ImageView) convert : new ImageView(a);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setBackgroundColor(Color.WHITE);
                float rr = ratio[p] > 0 ? ratio[p] : 1.414f;
                ListView.LayoutParams lp = new ListView.LayoutParams(-1, Math.round(width * rr) + a.ui.dp(8));
                iv.setLayoutParams(lp);
                iv.setPadding(0, 0, 0, a.ui.dp(8));
                iv.setTag(p);
                if (cache[p] != null) {
                    iv.setImageBitmap(cache[p]);
                    return iv;
                }
                iv.setImageDrawable(null);
                thread.execute(() -> {
                    if (gen != generation || pdf != r) return;
                    Bitmap b = null;
                    try {
                        synchronized (r) {
                            try (PdfRenderer.Page page = r.openPage(p)) {
                                float pr = (float) page.getHeight() / page.getWidth();
                                ratio[p] = pr;
                                int bw = Math.min(width, 2000);
                                b = Bitmap.createBitmap(bw, Math.max(1, Math.round(bw * pr)), Bitmap.Config.ARGB_8888);
                                b.eraseColor(Color.WHITE);
                                page.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    Bitmap done = b;
                    a.main.post(() -> {
                        if (gen != generation) return;
                        // keep only pages near the screen in memory
                        for (int k = 0; k < count; k++) if (Math.abs(k - p) > 6 && cache[k] != null) cache[k] = null;
                        cache[p] = done;
                        if (Integer.valueOf(p).equals(iv.getTag())) {
                            iv.setImageBitmap(done);
                            ListView.LayoutParams l2 = new ListView.LayoutParams(-1, Math.round(width * ratio[p]) + a.ui.dp(8));
                            iv.setLayoutParams(l2);
                        }
                    });
                });
                return iv;
            }
        };
        lv.setAdapter(adapter);
        lv.setOnScrollListener(new android.widget.AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(android.widget.AbsListView v, int s) {
            }

            @Override
            public void onScroll(android.widget.AbsListView v, int first, int visible, int total) {
                pageLabel.setVisibility(View.VISIBLE);
                pageLabel.setText((first + 1) + " / " + count);
            }
        });
        lv.setOnItemClickListener((parent, view, position, id) -> toggleBars());
        stage.addView(lv, new FrameLayout.LayoutParams(-1, -1));
    }

    // ------------------------------------------------------------------ text and other files

    private void showText(SafeStore.Item it, int gen) {
        Ui ui = a.ui;
        stage.setPadding(0, a.bars.top + ui.dp(58), 0, 0);
        ScrollView sv = new ScrollView(a);
        TextView t = ui.text("", 15, ui.text, false);
        t.setTypeface(it.mime.equals("text/plain") || it.mime.equals("text/markdown") ? Typeface.DEFAULT : Typeface.MONOSPACE);
        t.setTextIsSelectable(true);
        t.setPadding(ui.dp(20), ui.dp(12), ui.dp(20), a.bars.bottom + ui.dp(40));
        sv.addView(t);
        stage.addView(sv, new FrameLayout.LayoutParams(-1, -1));
        a.app.cpu.execute(() -> {
            try {
                byte[] data = a.store.read(it);
                String s = new String(data, StandardCharsets.UTF_8);
                VaultKdf.wipe(data);
                a.main.post(() -> {
                    if (gen == generation) t.setText(s);
                });
            } catch (Throwable e) {
                a.main.post(() -> a.toast(L.error(e)));
            }
        });
    }

    private void showOther(SafeStore.Item it) {
        Ui ui = a.ui;
        stage.removeAllViews();
        LinearLayout box = ui.vertical();
        box.setGravity(Gravity.CENTER);
        box.setPadding(ui.dp(36), 0, ui.dp(36), 0);
        box.addView(ui.badge(Home.iconFor(it), 96, ui.accentSoft, ui.accent, 28));
        TextView n = ui.text(it.name, 18, ui.text, true);
        n.setGravity(Gravity.CENTER);
        n.setPadding(0, ui.dp(18), 0, 0);
        box.addView(n, new LinearLayout.LayoutParams(-1, -2));
        TextView s = ui.text((it.extension().isEmpty() ? "" : it.extension() + " · ") + L.size(it.size), 14, ui.muted, false);
        s.setGravity(Gravity.CENTER);
        s.setPadding(0, ui.dp(4), 0, ui.dp(10));
        box.addView(s, new LinearLayout.LayoutParams(-1, -2));
        TextView why = ui.text(L.t("Vault Safe shows photos, videos, music, PDF and text. For this file use another app: it gets a temporary copy that is deleted when the safe locks.",
            "Vault Safe mostra foto, video, musica, PDF e testo. Per questo file usa un'altra app: riceve una copia temporanea che viene cancellata quando la cassaforte si blocca."),
            14, ui.muted, false);
        why.setGravity(Gravity.CENTER);
        box.addView(why, new LinearLayout.LayoutParams(-1, -2));
        Button open = ui.primary(L.t("Open with another app", "Apri con un'altra app"));
        open.setOnClickListener(v -> a.home.openWith(it));
        box.addView(open, ui.top(20));
        Button save = ui.outline(L.t("Save a copy outside", "Salva una copia fuori"));
        save.setOnClickListener(v -> a.home.exportCopies(java.util.Collections.singletonList(it)));
        box.addView(save, ui.top(10));
        stage.addView(box, new FrameLayout.LayoutParams(-1, -1));
        swipeable(box);
    }

    // ------------------------------------------------------------------ cleanup

    void release() {
        if (ticker != null) a.main.removeCallbacks(ticker);
        ticker = null;
        bottom = null;
        a.getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        MediaPlayer mp = player;
        player = null;
        if (mp != null) {
            try {
                mp.reset();
            } catch (Exception ignored) {
            }
            mp.release();
        }
        if (mediaReader != null) {
            try {
                mediaReader.close();
            } catch (Exception ignored) {
            }
            mediaReader = null;
        }
        PdfRenderer r = pdf;
        ParcelFileDescriptor fd = pdfFd;
        ExecutorService thread = pdfThread;
        pdf = null;
        pdfFd = null;
        pdfThread = null;
        if (thread != null) {
            thread.execute(() -> {
                if (r != null) {
                    synchronized (r) {
                        try {
                            r.close();
                        } catch (Exception ignored) {
                        }
                    }
                }
                if (fd != null) {
                    try {
                        fd.close();
                    } catch (Exception ignored) {
                    }
                }
            });
            thread.shutdown();
        }
        if (open && !barsShown) {
            android.view.WindowInsetsController c = a.getWindow().getInsetsController();
            if (c != null) c.show(android.view.WindowInsets.Type.systemBars());
        }
    }
}
