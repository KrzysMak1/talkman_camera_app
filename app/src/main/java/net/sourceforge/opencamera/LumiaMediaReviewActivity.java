// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera;

import android.app.Activity;
import android.app.KeyguardManager;
import android.app.PendingIntent;
import android.app.RecoverableSecurityException;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ClipData;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.IntentSender;
import android.content.SharedPreferences;
import android.database.ContentObserver;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.format.Formatter;
import android.util.DisplayMetrics;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.VideoView;
import android.window.OnBackInvokedDispatcher;

import androidx.exifinterface.media.ExifInterface;
import androidx.print.PrintHelper;
import androidx.viewpager.widget.PagerAdapter;
import androidx.viewpager.widget.ViewPager;

import net.sourceforge.opencamera.lumiaui.Epx;
import net.sourceforge.opencamera.lumiaui.MediaFinishing;
import net.sourceforge.opencamera.lumiaui.VideoTrimActivity;
import net.sourceforge.opencamera.lumiaui.ViewerBitmaps;
import net.sourceforge.opencamera.lumiaui.ViewerModel;
import net.sourceforge.opencamera.lumiaui.WinDialog;
import net.sourceforge.opencamera.lumiaui.WinFonts;
import net.sourceforge.opencamera.lumiaui.WinIconView;
import net.sourceforge.opencamera.lumiaui.WinNotice;
import net.sourceforge.opencamera.lumiaui.WinViewerChrome;
import net.sourceforge.opencamera.lumiaui.ZoomImageView;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.text.DateFormat;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The Windows Photos viewer (wp_ss_20261124_0063..0066) for what the camera saved: the item opened from
 *  the viewfinder thumbnail and, by swiping, the other items of the same folder. */
public class LumiaMediaReviewActivity extends Activity implements WinViewerChrome.Listener {
    private static final String TAG = "LumiaMediaReview";
    private static final int TRIM = 1;
    private static final int DELETE_GRANTED = 2; // the system removed the item
    private static final int DELETE_RETRY = 3; // Android 10: access granted, delete again
    private static final String STATE_URI = "review_uri";
    private static final String STATE_MIME = "review_mime";
    private static final String STATE_DELETING = "delete_uri";
    private static final String STATE_DELETING_MIME = "delete_mime";
    private static final String STATE_DELETING_NAME = "delete_name";
    private static final String STATE_DELETING_RAW = "delete_raw";
    private static final String VIDEO_POSITION = "video_position";
    private static final String STILL_NAMES = "lumia_viewer_still";
    private static final String MOVING_NAMES = "lumia_viewer_moving";
    private static final int ZOOM_LIMIT = 4096;
    private static final long SLIDE_MS = 4000;
    private static final long HIDE_MS = 3000;

    private static final class Item {
        final Uri uri;
        final String mime;
        final long id;

        Item(Uri uri, String mime) {
            this.uri = uri;
            this.mime = mime;
            long row = -1;
            if (ContentResolver.SCHEME_CONTENT.equals(uri.getScheme()) && MediaStore.AUTHORITY.equals(uri.getAuthority())) {
                try {
                    row = ContentUris.parseId(uri);
                } catch (NumberFormatException | UnsupportedOperationException ignored) {
                    // Not a single media row.
                }
            }
            id = row;
        }

        boolean video() {
            return mime.startsWith("video/");
        }
    }

    private static final class Page {
        final Item item;
        final ZoomImageView view;
        volatile boolean dead;
        boolean sharp;
        boolean failed;
        String signature;

        Page(Item item, ZoomImageView view) {
            this.item = item;
            this.view = view;
        }
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final List<Item> items = new ArrayList<>();
    private final Map<Item, Page> pages = new IdentityHashMap<>();
    private final Runnable tick = this::updateProgress;
    private final Runnable hideChrome = this::autoHide;
    private final Runnable slide = this::nextSlide;
    private final Runnable finishingChanged = () -> main.post(this::updateFinishing);
    private final Runnable checkChanged = this::checkCurrentChanged;

    private boolean secure;
    private boolean started;
    private Item current;
    private int generation; // of the current item; stale background results are dropped
    private int rollGeneration;

    private LockablePager pager;
    private Adapter adapter;
    private WinViewerChrome chrome;
    private VideoView video;
    private TextView loadError;
    private ContentObserver observer;

    private boolean playing;
    private boolean prepared;
    private boolean motionPlaying; // the video view shows the motion of a Living Image
    private int videoPosition;
    private int duration;
    private boolean finishing;
    private boolean slideshow;

    private boolean living;
    private boolean motionDisabled;
    private String currentName; // of a Living Image; the "show as still" choice is kept by name
    private File clip;
    private LinkedHashMap<String, byte[]> rich;
    private String richShown;

    private boolean frameMode;
    private volatile int frameWanted;
    private volatile boolean frameBusy;
    private MediaMetadataRetriever frames; // used on the io thread only
    private Page framePage; // shows the chosen frame instead of its own picture

    private Item deleting; // set until the delete is over, also while Android asks the user
    private String deletingName; // of the Rich Capture archive kept beside the photo
    private Uri deletingRaw; // the DNG, only when its own choice was taken
    private boolean preparingDelete;
    private boolean askingSystem; // the answer comes back even to a recreated activity
    private boolean rollLoaded;
    private BroadcastReceiver screenOff; // over the lock screen the viewer does not outlive the screen

    @Override
    protected void onCreate(Bundle savedState) {
        super.onCreate(savedState);
        Uri source = getIntent().getData();
        String type = getIntent().getType();
        if (savedState != null && savedState.getString(STATE_URI) != null) {
            source = Uri.parse(savedState.getString(STATE_URI));
            type = savedState.getString(STATE_MIME);
        }
        // Once unlocked, a recreated viewer is an ordinary one.
        secure = getIntent().getBooleanExtra(LumiaLivingViewerActivity.EXTRA_SECURE, false)
                && LumiaLockedSession.locked(this);
        if (source == null || (secure && !LumiaLockedSession.contains(source.toString()))) {
            finish();
            return;
        }
        if (type == null) type = getContentResolver().getType(source);
        String mime = LumiaReviewMedia.resolveMime(type, null);
        if (mime == null) {
            finish();
            return;
        }
        if (secure) {
            showOverLock(true); // like the camera itself: this session's photos over the lock screen
            screenOff = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    finish();
                }
            };
            registerReceiver(screenOff, new IntentFilter(Intent.ACTION_SCREEN_OFF));
        }
        if (savedState != null && savedState.getString(STATE_DELETING) != null) {
            deleting = new Item(Uri.parse(savedState.getString(STATE_DELETING)),
                    savedState.getString(STATE_DELETING_MIME));
            deletingName = savedState.getString(STATE_DELETING_NAME);
            String raw = savedState.getString(STATE_DELETING_RAW);
            deletingRaw = raw == null ? null : Uri.parse(raw);
            askingSystem = true;
        }
        videoPosition = savedState == null ? 0 : savedState.getInt(VIDEO_POSITION);
        current = new Item(source, mime);
        items.add(current);
        buildView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // onBackPressed() is no longer called with predictive back (targetSdk 36 on Android 16+).
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::goBack);
        }
        setupCurrent(videoPosition);
    }

    private void buildView() {
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        pager = new LockablePager(this);
        adapter = new Adapter();
        pager.setPageMargin(px(12));
        pager.setAdapter(adapter);
        pager.addOnPageChangeListener(new ViewPager.SimpleOnPageChangeListener() {
            @Override public void onPageSelected(int position) {
                select(position);
            }

            @Override public void onPageScrollStateChanged(int state) {
                if (state == ViewPager.SCROLL_STATE_DRAGGING) {
                    stopVideo();
                    chrome.collapse();
                }
            }
        });
        root.addView(pager, new FrameLayout.LayoutParams(-1, -1));
        video = new VideoView(this);
        video.setVisibility(View.INVISIBLE);
        video.setFocusable(false);
        video.setOnPreparedListener(player -> {
            prepared = true;
            if (!motionPlaying) {
                duration = video.getDuration();
                video.seekTo(Math.max(1, videoPosition));
                updateProgress();
            }
        });
        video.setOnCompletionListener(player -> {
            stopVideo();
            videoPosition = 0;
            chrome.setProgress(0, duration);
            if (current.video()) chrome.setShown(true);
        });
        video.setOnErrorListener((player, what, extra) -> {
            Log.w(TAG, "LIVING_VIEWER_PLAY_ERROR " + what + "/" + extra);
            boolean wasMotion = motionPlaying;
            stopVideo();
            if (!wasMotion) WinNotice.show(this, getText(R.string.lumia_review_open_failed));
            return true;
        });
        root.addView(video, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        loadError = new TextView(this);
        loadError.setGravity(Gravity.CENTER);
        loadError.setText(R.string.lumia_review_open_failed);
        loadError.setTypeface(WinFonts.REGULAR.get(this));
        loadError.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(this, 15));
        loadError.setTextColor(Color.WHITE);
        loadError.setVisibility(View.GONE);
        root.addView(loadError, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        chrome = new WinViewerChrome(this, this);
        root.addView(chrome, new FrameLayout.LayoutParams(-1, -1));
        LumiaSystemBars.pad(root);
        setContentView(root);
    }

    // ---- lifecycle ----

    @Override
    protected void onStart() {
        super.onStart();
        if (current == null) return;
        if (secure && LumiaLockedSession.locked(this) && !LumiaLockedSession.contains(current.uri.toString())) {
            finish(); // another locked session than the one this photo belongs to
            return;
        }
        started = true;
        MediaFinishing.addListener(finishingChanged);
        observe(current.uri);
        for (Page page : pages.values()) if (!page.view.hasBitmap()) load(page);
        updateFinishing();
        loadRoll();
    }

    @Override
    protected void onResume() {
        super.onResume();
        // unlocked in the meantime: the next lock covers this screen like any other
        if (secure && !LumiaLockedSession.locked(this)) showOverLock(false);
        if (current == null || playing) return;
        chrome.setPlay(current.video() ? WinViewerChrome.Play.PLAY : WinViewerChrome.Play.NONE);
        if (current.video() && videoPosition > 0 && !prepared) showVideo(false); // the paused frame again
    }

    @Override
    protected void onPause() {
        if (current != null) {
            stopSlideshow();
            rememberPosition();
            stopVideo();
        }
        super.onPause();
    }

    @Override
    protected void onStop() {
        if (current != null) {
            started = false;
            MediaFinishing.removeListener(finishingChanged);
            unobserve();
            main.removeCallbacks(checkChanged);
            if (frameMode) exitFrames(false);
            richShown = null;
            for (Page page : pages.values()) {
                page.view.setBitmap(null, false);
                page.sharp = false;
            }
        }
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (screenOff != null) unregisterReceiver(screenOff);
        screenOff = null;
        main.removeCallbacksAndMessages(null);
        final File oldClip = clip;
        io.execute(() -> {
            releaseFrames();
            if (oldClip != null && !oldClip.delete()) Log.d(TAG, "clip already gone");
        });
        io.shutdown();
        super.onDestroy();
    }

    @Override
    protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        if (current == null) return;
        rememberPosition();
        state.putString(STATE_URI, current.uri.toString());
        state.putString(STATE_MIME, current.mime);
        state.putInt(VIDEO_POSITION, videoPosition);
        if (deleting != null && askingSystem) {
            state.putString(STATE_DELETING, deleting.uri.toString());
            state.putString(STATE_DELETING_MIME, deleting.mime);
            state.putString(STATE_DELETING_NAME, deletingName);
            state.putString(STATE_DELETING_RAW, deletingRaw == null ? null : deletingRaw.toString());
        }
    }

    @Override
    public void onBackPressed() {
        goBack();
    }

    private void goBack() {
        if (slideshow) {
            stopSlideshow();
        } else if (chrome.isExpanded()) {
            closePanel();
        } else if (frameMode) {
            exitFrames(true);
        } else {
            finish();
        }
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (slideshow && event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            stopSlideshow();
            return true; // this touch only ends the slide show
        }
        return super.dispatchTouchEvent(event);
    }

    // ---- the items ----

    /** Fills the pager with the folder of the current item, newest first. */
    private void loadRoll() {
        if (deleting != null) return; // listed again when the delete is over
        final int request = ++rollGeneration;
        final Item wanted = current;
        io.execute(() -> {
            List<Item> roll = new ArrayList<>();
            boolean exists = exists(wanted.uri);
            try {
                if (wanted.id >= 0 || (!exists && !secure)) roll = queryRoll(wanted);
            } catch (RuntimeException e) {
                Log.w(TAG, "Cannot list the folder", e);
            }
            final List<Item> found = roll;
            main.post(() -> {
                if (request == rollGeneration && !isDestroyed()) showRoll(found, wanted, exists);
            });
        });
    }

    private boolean exists(Uri uri) {
        try (android.os.ParcelFileDescriptor file = getContentResolver().openFileDescriptor(uri, "r")) {
            return file != null;
        } catch (Exception e) {
            return false;
        }
    }

    private List<Item> queryRoll(Item wanted) {
        Uri files = MediaStore.Files.getContentUri("external");
        boolean scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        String pathColumn = scoped ? "relative_path" : MediaStore.MediaColumns.DATA;
        String folder = null;
        if (wanted.id >= 0) {
            try (Cursor c = getContentResolver().query(files, new String[]{pathColumn},
                    MediaStore.MediaColumns._ID + "=?", new String[]{String.valueOf(wanted.id)}, null)) {
                if (c != null && c.moveToFirst()) folder = c.getString(0);
            }
        }
        if (folder != null && !scoped) folder = folder.substring(0, folder.lastIndexOf('/') + 1);
        if (folder == null) {
            folder = LumiaLivingViewerActivity.folder(this) + "/";
            if (!scoped) folder = new File(android.os.Environment.getExternalStorageDirectory(), folder) + "/";
        }
        String where = MediaStore.Files.FileColumns.MEDIA_TYPE + " IN (1,3) AND "
                + (scoped ? "relative_path=? AND is_pending=0" : pathColumn + " LIKE ?");
        List<Item> roll = new ArrayList<>();
        try (Cursor c = getContentResolver().query(files, new String[]{MediaStore.MediaColumns._ID,
                        MediaStore.Files.FileColumns.MEDIA_TYPE, MediaStore.MediaColumns.MIME_TYPE}, where,
                new String[]{scoped ? folder : folder + "%"},
                MediaStore.MediaColumns.DATE_ADDED + " DESC, " + MediaStore.MediaColumns._ID + " DESC")) {
            while (c != null && c.moveToNext()) {
                String mime = LumiaReviewMedia.resolveMime(c.getString(2), null);
                if (mime == null) continue;
                Uri collection = c.getInt(1) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO
                        ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : MediaStore.Images.Media.EXTERNAL_CONTENT_URI;
                Uri uri = ContentUris.withAppendedId(collection, c.getLong(0));
                if (secure && !LumiaLockedSession.contains(uri.toString())) continue;
                roll.add(new Item(uri, mime));
            }
        }
        return roll;
    }

    private void showRoll(List<Item> roll, Item wanted, boolean exists) {
        if (wanted != current || deleting != null) return;
        rollLoaded = true;
        if (!exists && roll.isEmpty()) {
            finish(); // nothing left to show
            return;
        }
        int index = -1;
        for (int i = 0; i < roll.size(); i++) {
            if (wanted.id >= 0 && roll.get(i).id == wanted.id) {
                index = i;
                break;
            }
        }
        if (index >= 0) {
            roll.set(index, wanted);
        } else if (!exists) {
            index = 0; // the remembered item was deleted: show the newest one
        } else {
            return;
        }
        // Keep the objects of items already listed, so their pages are not rebuilt.
        Map<Uri, Item> known = new java.util.HashMap<>();
        for (Item item : items) known.put(item.uri, item);
        for (int i = 0; i < roll.size(); i++) {
            Item old = known.get(roll.get(i).uri);
            if (old != null && i != index) roll.set(i, old);
        }
        items.clear();
        items.addAll(roll);
        adapter.notifyDataSetChanged();
        pager.setCurrentItem(index, false);
        select(index);
    }

    private void select(int position) {
        if (position < 0 || position >= items.size() || items.get(position) == current) return;
        Page old = pages.get(current);
        if (old != null && !old.dead) {
            old.view.resetZoom();
            if (old.sharp || richShown != null) {
                old.sharp = false;
                load(old);
            }
        }
        stopVideo(); // before the position is reset for the new item
        current = items.get(position);
        videoPosition = 0;
        setupCurrent(0);
    }

    /** Resets everything which belongs to one item and reads what the new one offers. */
    private void setupCurrent(int restorePosition) {
        final int request = ++generation;
        if (frameMode) leaveFrames(); // the item changed under the frame selection
        stopVideo();
        final Item item = current;
        final File oldClip = clip;
        clip = null;
        living = false;
        motionDisabled = false;
        currentName = null;
        rich = null;
        richShown = null;
        duration = 0;
        chrome.collapse();
        chrome.setVideo(item.video());
        chrome.setPlay(item.video() ? WinViewerChrome.Play.PLAY : WinViewerChrome.Play.NONE);
        chrome.setProgress(restorePosition, 0);
        Page page = pages.get(item);
        loadError.setVisibility(page != null && page.failed ? View.VISIBLE : View.GONE);
        finishing = false;
        if (started) observe(item.uri);
        updateFinishing();
        io.execute(() -> {
            if (oldClip != null && !oldClip.delete()) Log.d(TAG, "clip already gone");
            if (item.video()) {
                MediaMetadataRetriever retriever = null;
                long length = 0;
                try {
                    retriever = ViewerBitmaps.open(this, item.uri);
                    length = ViewerBitmaps.duration(retriever);
                } catch (RuntimeException e) {
                    Log.w(TAG, "Unable to read the video", e);
                } finally {
                    ViewerBitmaps.release(retriever);
                }
                final int total = (int) length;
                main.post(() -> {
                    if (request != generation || isDestroyed()) return;
                    if (duration == 0) duration = total;
                    chrome.setProgress(videoPosition, duration);
                });
                return;
            }
            File motion = null;
            boolean disabled = false;
            if ("image/jpeg".equals(item.mime) && LumiaLivingViewerActivity.isLivingImage(this, item.uri)) {
                motion = new File(getCacheDir(), "living-view-" + System.identityHashCode(this) + "-" + request + ".mp4");
                try {
                    disabled = LumiaLivingViewerActivity.extractMotion(this, item.uri, motion);
                } catch (Exception e) {
                    Log.w(TAG, "LIVING_VIEWER_LOAD_FAILED " + e);
                    motion = null;
                }
            }
            final String name = motion == null ? null : LumiaLivingViewerActivity.displayName(this, item.uri);
            // over the lock screen: view only, like Windows
            LinkedHashMap<String, byte[]> versions = secure ? null : LumiaLivingViewerActivity.loadRich(this, item.uri);
            final File found = motion;
            final boolean still = disabled;
            main.post(() -> {
                if (request != generation || isDestroyed()) {
                    if (found != null && !found.delete()) Log.d(TAG, "clip already gone");
                    return;
                }
                clip = found;
                living = found != null;
                motionDisabled = still;
                currentName = name;
                rich = versions;
                if (living && !shownAsStill()) playMotion();
            });
        });
    }

    // ---- pages ----

    private void load(Page page) {
        if (!started || page.dead) return;
        final Item item = page.item;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        final int limit = Math.max(metrics.widthPixels, metrics.heightPixels);
        io.execute(() -> {
            if (page.dead) return;
            Bitmap bitmap = null;
            MediaMetadataRetriever retriever = null;
            try {
                if (item.video()) {
                    retriever = ViewerBitmaps.open(this, item.uri);
                    bitmap = ViewerBitmaps.frame(retriever, 0, limit);
                } else {
                    bitmap = ViewerBitmaps.photo(getContentResolver(), item.uri, limit);
                }
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "Unable to open " + (item.video() ? "video" : "photo"), e);
            } finally {
                ViewerBitmaps.release(retriever);
            }
            final Bitmap decoded = bitmap;
            final String signature = signature(item.uri);
            main.post(() -> {
                if (page.dead || !started) return;
                page.signature = signature;
                // A video without a readable first frame still plays.
                page.failed = decoded == null && !item.video();
                if (item == current) loadError.setVisibility(page.failed ? View.VISIBLE : View.GONE);
                boolean replaced = item == current && (frameMode || richShown != null);
                if (decoded != null && !replaced) page.view.setBitmap(decoded, page.view.isZoomed());
            });
        });
    }

    private void loadSharp(Page page) {
        if (page.sharp || page.item.video() || richShown != null) return;
        page.sharp = true;
        io.execute(() -> {
            if (page.dead) return;
            try {
                Bitmap bitmap = ViewerBitmaps.photo(getContentResolver(), page.item.uri, ZOOM_LIMIT);
                main.post(() -> {
                    if (!page.dead && started && page.sharp && page.item == current) page.view.setBitmap(bitmap, true);
                });
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "No memory for the zoomed photo", e);
            }
        });
    }

    private final class Adapter extends PagerAdapter {
        @Override public int getCount() {
            return items.size();
        }

        @Override public Object instantiateItem(ViewGroup container, int position) {
            Item item = items.get(position);
            ZoomImageView view = new ZoomImageView(container.getContext());
            Page page = new Page(item, view);
            view.setZoomable(!item.video());
            view.setContentDescription(getText(item.video() ? R.string.lumia_review_video
                    : R.string.lumia_review_photo));
            view.setListener(new ZoomImageView.Listener() {
                @Override public void onTap() {
                    tapped();
                }

                @Override public void onZoomed() {
                    stopVideo();
                    loadSharp(page);
                }
            });
            container.addView(view);
            pages.put(item, page);
            load(page);
            return page;
        }

        @Override public void destroyItem(ViewGroup container, int position, Object object) {
            Page page = (Page) object;
            page.dead = true;
            page.view.setBitmap(null, false);
            container.removeView(page.view);
            if (pages.get(page.item) == page) pages.remove(page.item);
        }

        @Override public boolean isViewFromObject(View view, Object object) {
            return ((Page) object).view == view;
        }

        @Override public int getItemPosition(Object object) {
            int index = items.indexOf(((Page) object).item);
            return index < 0 ? POSITION_NONE : index;
        }
    }

    /** Swiping is off while a frame of one item is being chosen. */
    private static final class LockablePager extends ViewPager {
        boolean locked;

        LockablePager(Context context) {
            super(context);
        }

        @Override public boolean onInterceptTouchEvent(MotionEvent event) {
            try {
                return !locked && super.onInterceptTouchEvent(event);
            } catch (IllegalArgumentException e) {
                return false; // ViewPager loses track of a pointer when a pinch ends outside it
            }
        }

        @SuppressWarnings("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            try {
                return !locked && super.onTouchEvent(event);
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
    }

    // ---- follow changes of the shown file (background processing, other apps) ----

    private String signature(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{MediaStore.MediaColumns.SIZE,
                MediaStore.MediaColumns.DATE_MODIFIED}, null, null, null)) {
            return c != null && c.moveToFirst() ? c.getLong(0) + ":" + c.getLong(1) : null;
        } catch (Exception e) {
            return null;
        }
    }

    private void observe(Uri uri) {
        unobserve();
        observer = new ContentObserver(main) {
            @Override public void onChange(boolean selfChange) {
                main.removeCallbacks(checkChanged);
                main.postDelayed(checkChanged, 300);
            }
        };
        try {
            getContentResolver().registerContentObserver(uri, false, observer);
        } catch (SecurityException e) {
            observer = null;
        }
    }

    private void unobserve() {
        if (observer != null) getContentResolver().unregisterContentObserver(observer);
        observer = null;
    }

    private void checkCurrentChanged() {
        final Page page = pages.get(current);
        if (deleting != null || page == null || page.signature == null) return;
        final Uri uri = page.item.uri;
        io.execute(() -> {
            String now = signature(uri);
            main.post(() -> {
                if (page.dead || !started || page.item != current) return;
                if (now == null) {
                    loadRoll(); // deleted elsewhere
                } else if (!now.equals(page.signature)) {
                    page.sharp = false;
                    load(page);
                }
            });
        });
    }

    private void updateFinishing() {
        if (current == null || isDestroyed()) return;
        boolean active = MediaFinishing.isPending(current.uri.toString());
        chrome.setFinishing(active);
        if (finishing && !active) {
            Page page = pages.get(current);
            if (page != null) load(page);
        }
        finishing = active;
    }

    // ---- playback ----

    private void tapped() {
        if (chrome.isExpanded()) {
            closePanel();
        } else if (!frameMode) {
            chrome.setShown(!chrome.isChromeShown());
            Page page = pages.get(current);
            if (living && !shownAsStill() && richShown == null && page != null && !page.view.isZoomed()) playMotion();
        }
    }

    private boolean shownAsStill() {
        String name = currentName;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        Boolean choice = null;
        if (prefs.getStringSet(STILL_NAMES, Collections.emptySet()).contains(name)) choice = true;
        else if (prefs.getStringSet(MOVING_NAMES, Collections.emptySet()).contains(name)) choice = false;
        return ViewerModel.still(choice, motionDisabled);
    }

    /** The viewer remembers the choice; the photo file is not rewritten. */
    private void setStill(boolean still) {
        String name = currentName;
        if (name == null) return;
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(this);
        Set<String> stills = new HashSet<>(prefs.getStringSet(STILL_NAMES, Collections.emptySet()));
        Set<String> moving = new HashSet<>(prefs.getStringSet(MOVING_NAMES, Collections.emptySet()));
        stills.remove(name);
        moving.remove(name);
        (still ? stills : moving).add(name);
        prefs.edit().putStringSet(STILL_NAMES, stills).putStringSet(MOVING_NAMES, moving).apply();
        if (still) stopVideo();
        else playMotion();
    }

    private void playMotion() {
        if (clip == null || !started || frameMode) return;
        stopVideo();
        if (richShown != null) {
            richShown = null;
            Page page = pages.get(current);
            if (page != null) load(page);
        }
        motionPlaying = true;
        video.setVisibility(View.VISIBLE);
        video.setVideoPath(clip.getPath());
        video.start();
        Log.i(TAG, "LIVING_VIEWER_PLAY");
    }

    private void showVideo(boolean play) {
        if (!prepared) {
            video.setVisibility(View.VISIBLE);
            video.setVideoURI(current.uri);
        }
        if (play) {
            video.start();
            playing = true;
            chrome.setPlay(WinViewerChrome.Play.PAUSE);
            main.removeCallbacks(tick);
            main.post(tick);
            main.removeCallbacks(hideChrome);
            main.postDelayed(hideChrome, HIDE_MS);
        }
    }

    private void updateProgress() {
        if (motionPlaying) return;
        if (playing) {
            if (prepared) videoPosition = video.getCurrentPosition();
            main.postDelayed(tick, 200);
        }
        chrome.setProgress(videoPosition, duration);
    }

    private void rememberPosition() {
        if (prepared && !motionPlaying) videoPosition = video.getCurrentPosition();
    }

    private void stopVideo() {
        main.removeCallbacks(tick);
        main.removeCallbacks(hideChrome);
        rememberPosition();
        video.stopPlayback();
        playing = prepared = motionPlaying = false;
        video.setVisibility(View.INVISIBLE);
        if (current != null && current.video()) chrome.setPlay(WinViewerChrome.Play.PLAY);
    }

    @Override
    public void onPlayPause() {
        if (playing) {
            video.pause();
            playing = false;
            main.removeCallbacks(tick);
            main.removeCallbacks(hideChrome);
            chrome.setPlay(WinViewerChrome.Play.PLAY);
        } else {
            showVideo(true);
        }
    }

    @Override
    public void onSeek(int milliseconds, boolean finished) {
        if (frameMode) {
            requestFrame(milliseconds);
            return;
        }
        videoPosition = milliseconds;
        main.removeCallbacks(hideChrome);
        if (prepared) video.seekTo(milliseconds);
        else showVideo(false);
        chrome.setProgress(milliseconds, duration);
        if (finished && playing) main.postDelayed(hideChrome, HIDE_MS);
    }

    private void autoHide() {
        if (playing && !chrome.isExpanded()) chrome.setShown(false);
    }

    // ---- frame selection (Living Image motion or video) ----

    private void enterFrames() {
        rememberPosition();
        stopVideo();
        final int request = generation;
        final Uri source = living ? Uri.fromFile(clip) : current.uri;
        final int start = living ? -1 : videoPosition;
        io.execute(() -> {
            releaseFrames();
            try {
                frames = ViewerBitmaps.open(this, source);
            } catch (RuntimeException e) {
                Log.w(TAG, "No frames", e);
            }
            final int length = frames == null ? 0 : (int) ViewerBitmaps.duration(frames);
            main.post(() -> {
                if (request != generation || isDestroyed() || !started) return;
                if (length <= 0) {
                    WinNotice.show(this, getText(R.string.lumia_review_open_failed));
                    return;
                }
                stopVideo(); // the play button stays usable while the frames open
                frameMode = true;
                duration = length;
                pager.locked = true;
                framePage = pages.get(current);
                if (framePage != null) framePage.view.setZoomable(false);
                chrome.setFrameMode(true);
                requestFrame(start < 0 ? length : start);
            });
        });
    }

    /** Decodes off the UI thread; while the finger moves only the latest position is decoded. */
    private void requestFrame(int milliseconds) {
        frameWanted = milliseconds;
        chrome.setProgress(milliseconds, duration);
        if (frameBusy) return;
        frameBusy = true;
        final int request = generation;
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        final int limit = Math.max(metrics.widthPixels, metrics.heightPixels);
        io.execute(() -> {
            int wanted = frameWanted;
            Bitmap frame = null;
            try {
                if (frames != null) frame = ViewerBitmaps.frame(frames, wanted * 1000L, limit);
            } catch (RuntimeException | OutOfMemoryError e) {
                Log.w(TAG, "Frame not decoded", e);
            }
            final Bitmap decoded = frame;
            main.post(() -> {
                frameBusy = false;
                if (request != generation || !frameMode) return;
                Page page = pages.get(current);
                if (page != null && decoded != null) page.view.setBitmap(decoded, false);
                if (frameWanted != wanted) requestFrame(frameWanted);
            });
        });
    }

    private void leaveFrames() {
        frameMode = false;
        pager.locked = false;
        chrome.setFrameMode(false);
        io.execute(this::releaseFrames);
        if (framePage != null && !framePage.dead) {
            framePage.view.setZoomable(!framePage.item.video());
            load(framePage);
        }
        framePage = null;
    }

    private void exitFrames(boolean replay) {
        leaveFrames();
        if (living && replay) playMotion();
        if (current.video()) chrome.setProgress(videoPosition, duration);
        if (started) loadRoll(); // lists the saved frames
    }

    private void releaseFrames() {
        ViewerBitmaps.release(frames);
        frames = null;
    }

    @Override
    public void onCancelFrame() {
        exitFrames(true);
    }

    @Override
    public void onSaveFrame() {
        final int at = frameWanted;
        final String name = (living ? "LI_" : "VID_") + stamp() + "_frame.jpg";
        io.execute(() -> {
            try {
                Bitmap frame = frames == null ? null
                        : frames.getFrameAtTime(at * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
                if (frame == null) throw new IllegalStateException("no frame");
                ByteArrayOutputStream jpeg = new ByteArrayOutputStream();
                frame.compress(Bitmap.CompressFormat.JPEG, 95, jpeg);
                Uri saved = LumiaLivingViewerActivity.saveNew(this, false, name,
                        new ByteArrayInputStream(jpeg.toByteArray()));
                listInSession(saved);
                Log.i(TAG, "LIVING_EXPORT_FRAME " + saved + " " + frame.getWidth() + "x" + frame.getHeight());
                exported(getString(R.string.lumia_review_frame_saved, LumiaLivingViewerActivity.folder(this)));
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "LIVING_EXPORT_FRAME_FAILED " + e);
                exported(getString(R.string.lumia_viewer_save_failed));
            }
        });
    }

    private void saveMotion() {
        final File source = clip;
        if (source == null) return;
        final String name = "LI_" + stamp() + ".mp4";
        io.execute(() -> {
            try (InputStream in = new FileInputStream(source)) {
                Uri saved = LumiaLivingViewerActivity.saveNew(this, true, name, in);
                listInSession(saved);
                Log.i(TAG, "LIVING_EXPORT_VIDEO " + saved + " bytes=" + source.length());
                exported(getString(R.string.lumia_review_video_saved, LumiaLivingViewerActivity.folder(this)));
            } catch (Exception e) {
                Log.w(TAG, "LIVING_EXPORT_VIDEO_FAILED " + e);
                exported(getString(R.string.lumia_review_video_save_failed));
            }
        });
    }

    private void showVersion(String key) {
        byte[] jpeg = rich == null ? null : rich.get(key);
        if (jpeg == null) return;
        stopVideo();
        richShown = key;
        final Page page = pages.get(current);
        DisplayMetrics metrics = getResources().getDisplayMetrics();
        final int limit = Math.max(metrics.widthPixels, metrics.heightPixels);
        io.execute(() -> {
            try {
                Bitmap bitmap = ViewerBitmaps.bytes(jpeg, limit);
                main.post(() -> {
                    if (page != null && !page.dead && key.equals(richShown)) {
                        page.view.setBitmap(bitmap, false);
                        Log.i(TAG, "RICH_VIEWER_SHOW " + key);
                    }
                });
            } catch (Exception | OutOfMemoryError e) {
                Log.w(TAG, "RICH_VIEWER_FAILED " + e);
            }
        });
    }

    private void saveVersion() {
        final String key = richShown;
        final byte[] jpeg = key == null || rich == null ? null : rich.get(key);
        if (jpeg == null) return;
        final Uri uri = current.uri;
        io.execute(() -> {
            try {
                String base = LumiaLivingViewerActivity.displayName(this, uri);
                base = base == null ? "WP_" + stamp() : base.replaceFirst("\\.[^.]*$", "");
                Uri saved = LumiaLivingViewerActivity.saveNew(this, false,
                        base + "_" + key.replace("HDR.jpg", "").replace(".jpg", "") + ".jpg",
                        new ByteArrayInputStream(jpeg));
                Log.i(TAG, "RICH_EXPORT " + key + " " + saved);
                exported(getString(R.string.lumia_review_rich_saved, LumiaLivingViewerActivity.richLabel(this, key),
                        LumiaLivingViewerActivity.folder(this)));
            } catch (Exception e) {
                Log.w(TAG, "RICH_EXPORT_FAILED " + e);
                exported(getString(R.string.lumia_viewer_save_failed));
            }
        });
    }

    /** Result of an export, from the io thread. */
    private void exported(String message) {
        main.post(() -> {
            if (isDestroyed() || isFinishing()) return;
            WinNotice.show(this, message);
            if (!frameMode) loadRoll();
        });
    }

    private void listInSession(Uri saved) {
        if (secure) LumiaLockedSession.record(this, saved.toString(), System.currentTimeMillis());
    }

    private static String stamp() {
        return new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
    }

    // ---- commands ----

    private void closePanel() {
        chrome.collapse();
        chrome.setPlay(playing ? WinViewerChrome.Play.PAUSE
                : current.video() ? WinViewerChrome.Play.PLAY : WinViewerChrome.Play.NONE);
    }

    /** Commands which leave this screen or change files need the phone unlocked. */
    private void unlockThen(Runnable action) {
        if (!LumiaLockedSession.locked(this)) {
            action.run();
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            KeyguardManager keyguard = (KeyguardManager) getSystemService(Context.KEYGUARD_SERVICE);
            keyguard.requestDismissKeyguard(this, new KeyguardManager.KeyguardDismissCallback() {
                @Override public void onDismissSucceeded() {
                    showOverLock(false);
                    action.run();
                }
            });
        } else {
            WinNotice.show(this, getText(R.string.lumia_viewer_unlock_first));
        }
    }

    private void showOverLock(boolean show) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(show);
        } else if (show) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED);
        }
    }

    private void start(Intent intent) {
        try {
            startActivity(intent);
        } catch (ActivityNotFoundException | SecurityException e) {
            WinNotice.show(this, getText(R.string.lumia_viewer_no_app));
        }
    }

    private Intent forCurrent(String action) {
        return new Intent(action).setDataAndType(current.uri, current.mime)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
    }

    @Override
    public void onAllPhotos() {
        unlockThen(() -> {
            try {
                startActivity(Intent.makeMainSelectorActivity(Intent.ACTION_MAIN, Intent.CATEGORY_APP_GALLERY)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (ActivityNotFoundException | SecurityException e) {
                start(new Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI));
            }
        });
    }

    @Override
    public void onShare() {
        unlockThen(() -> {
            Intent send = new Intent(Intent.ACTION_SEND).setType(current.mime)
                    .putExtra(Intent.EXTRA_STREAM, current.uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            send.setClipData(ClipData.newRawUri(null, current.uri));
            start(Intent.createChooser(send, getText(R.string.lumia_viewer_share)));
        });
    }

    @Override
    public void onEdit() {
        if (current.video()) {
            if (chrome.isExpanded()) {
                closePanel();
                return;
            }
            stopVideo();
            List<WinViewerChrome.Row> rows = new ArrayList<>();
            for (ViewerModel.Edit edit : ViewerModel.videoEdits("video/mp4".equals(current.mime))) {
                if (edit == ViewerModel.Edit.SAVE_FRAMES) {
                    rows.add(new WinViewerChrome.Row(getText(R.string.lumia_viewer_save_frames),
                            WinIconView.Icon.FRAMES, false, false, this::enterFrames));
                } else {
                    rows.add(new WinViewerChrome.Row(getText(R.string.win_NLNokiaCameraCaptureTrimButtonText),
                            WinIconView.Icon.TRIM, true, false, () -> unlockThen(this::trim)));
                }
            }
            chrome.showSheet(rows);
        } else {
            unlockThen(() -> {
                Intent edit = forCurrent(Intent.ACTION_EDIT).addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
                try {
                    startActivity(Intent.createChooser(edit, getText(R.string.lumia_viewer_edit)));
                } catch (SecurityException e) {
                    // No write access to hand over: the editor saves a copy.
                    start(Intent.createChooser(forCurrent(Intent.ACTION_EDIT), getText(R.string.lumia_viewer_edit)));
                }
            });
        }
    }

    private void trim() {
        try {
            startActivityForResult(new Intent(this, VideoTrimActivity.class).setData(current.uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), TRIM);
        } catch (ActivityNotFoundException | SecurityException e) {
            WinNotice.show(this, getText(R.string.lumia_viewer_no_app));
        }
    }

    @Override
    public void onMore() {
        if (chrome.isExpanded()) {
            closePanel();
            return;
        }
        int photos = 0;
        for (Item item : items) if (!item.video()) photos++;
        ViewerModel.Kind kind = current.video() ? ViewerModel.Kind.VIDEO
                : living ? ViewerModel.Kind.LIVING : ViewerModel.Kind.PHOTO;
        boolean still = living && shownAsStill();
        List<WinViewerChrome.Row> rows = new ArrayList<>();
        boolean own = false; // the port's own entries are set off from the Windows ones
        for (ViewerModel.Action action : ViewerModel.menu(kind, still, richShown != null, photos,
                PrintHelper.systemSupportsPrint())) {
            boolean port = action == ViewerModel.Action.PLAY_MOTION || action == ViewerModel.Action.SAVE_VERSION
                    || action == ViewerModel.Action.OPEN_GALLERY;
            boolean separated = (port && !own) || action == ViewerModel.Action.INFO;
            if (port && !own && rich != null) {
                for (String key : rich.keySet()) {
                    rows.add(row(LumiaLivingViewerActivity.richLabel(this, key), separated, key.equals(richShown),
                            () -> showVersion(key)));
                    separated = false;
                }
            }
            own |= port;
            rows.add(row(getText(label(action)), separated, false, () -> run(action)));
        }
        stopVideo();
        chrome.setShown(true);
        chrome.showMenu(rows);
    }

    private static WinViewerChrome.Row row(CharSequence label, boolean separated, boolean selected,
                                           Runnable action) {
        return new WinViewerChrome.Row(label, null, separated, selected, action);
    }

    private static int label(ViewerModel.Action action) {
        switch (action) {
            case SLIDESHOW: return R.string.lumia_viewer_slideshow;
            case PRINT: return R.string.lumia_viewer_print;
            case SHOW_STILL: return R.string.lumia_viewer_show_still;
            case SHOW_LIVING: return R.string.lumia_viewer_show_living;
            case SET_AS: return R.string.lumia_viewer_set_as;
            case PLAY_MOTION: return R.string.lumia_viewer_play_motion;
            case PICK_FRAME: return R.string.lumia_review_pick_frame;
            case SAVE_MOTION: return R.string.lumia_review_save_video;
            case SAVE_VERSION: return R.string.lumia_review_save_version;
            case OPEN_GALLERY: return R.string.lumia_review_open_gallery;
            case INFO:
            default: return R.string.lumia_viewer_info;
        }
    }

    private void run(ViewerModel.Action action) {
        switch (action) {
            case SLIDESHOW:
                startSlideshow();
                break;
            case PRINT:
                unlockThen(this::print);
                break;
            case SHOW_STILL:
                setStill(true);
                break;
            case SHOW_LIVING:
                setStill(false);
                break;
            case SET_AS:
                unlockThen(() -> {
                    Intent attach = forCurrent(Intent.ACTION_ATTACH_DATA).putExtra("mimeType", current.mime);
                    start(Intent.createChooser(attach, getText(R.string.lumia_viewer_set_as)));
                });
                break;
            case PLAY_MOTION:
                playMotion();
                break;
            case PICK_FRAME:
                enterFrames();
                break;
            case SAVE_MOTION:
                saveMotion();
                break;
            case SAVE_VERSION:
                saveVersion();
                break;
            case OPEN_GALLERY:
                unlockThen(() -> start(forCurrent(Intent.ACTION_VIEW)));
                break;
            case INFO:
                showInfo();
                break;
            default:
                break;
        }
    }

    private void print() {
        String name = LumiaLivingViewerActivity.displayName(this, current.uri);
        try {
            PrintHelper printer = new PrintHelper(this);
            printer.setScaleMode(PrintHelper.SCALE_MODE_FIT);
            printer.printBitmap(name == null ? "photo" : name, current.uri);
        } catch (java.io.FileNotFoundException | RuntimeException e) {
            Log.w(TAG, "Print failed", e);
            WinNotice.show(this, getText(R.string.lumia_review_open_failed));
        }
    }

    private void startSlideshow() {
        slideshow = true;
        stopVideo();
        chrome.setShown(false);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        main.postDelayed(slide, SLIDE_MS);
    }

    private void nextSlide() {
        boolean[] photo = new boolean[items.size()];
        for (int i = 0; i < photo.length; i++) photo[i] = !items.get(i).video();
        int next = ViewerModel.nextSlide(pager.getCurrentItem(), photo);
        if (next < 0) {
            stopSlideshow();
            return;
        }
        pager.setCurrentItem(next, true);
        main.postDelayed(slide, SLIDE_MS);
    }

    private void stopSlideshow() {
        if (!slideshow) return;
        slideshow = false;
        main.removeCallbacks(slide);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        chrome.setShown(true);
    }

    private void showInfo() {
        final Uri uri = current.uri;
        final boolean jpeg = "image/jpeg".equals(current.mime);
        io.execute(() -> {
            String info = describe(uri, jpeg);
            main.post(() -> {
                if (isDestroyed() || isFinishing()) return;
                WinDialog.show(this, getText(R.string.lumia_viewer_info), info,
                        getText(android.R.string.ok), null, null);
            });
        });
    }

    private String describe(Uri uri, boolean jpeg) {
        StringBuilder text = new StringBuilder();
        try (Cursor c = getContentResolver().query(uri, null, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                line(text, R.string.lumia_viewer_info_name, value(c, MediaStore.MediaColumns.DISPLAY_NAME));
                long date = number(c, "datetaken");
                if (date == 0) date = number(c, MediaStore.MediaColumns.DATE_ADDED) * 1000;
                if (date == 0) date = number(c, DocumentsContract.Document.COLUMN_LAST_MODIFIED);
                if (date != 0) {
                    line(text, R.string.lumia_viewer_info_date,
                            DateFormat.getDateTimeInstance(DateFormat.LONG, DateFormat.SHORT).format(new Date(date)));
                }
                long size = number(c, MediaStore.MediaColumns.SIZE);
                if (size > 0) line(text, R.string.lumia_viewer_info_size, Formatter.formatShortFileSize(this, size));
                long width = number(c, MediaStore.MediaColumns.WIDTH), height = number(c, MediaStore.MediaColumns.HEIGHT);
                if (width > 0 && height > 0) line(text, R.string.lumia_viewer_info_dimensions, width + " × " + height);
                long length = number(c, "duration");
                if (length > 0) line(text, R.string.lumia_viewer_info_duration, ViewerModel.time(length));
                line(text, R.string.lumia_viewer_info_folder, value(c, "relative_path"));
            }
        } catch (Exception e) {
            Log.w(TAG, "No file information", e);
        }
        if (jpeg) {
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                ExifInterface exif = new ExifInterface(in);
                String model = exif.getAttribute(ExifInterface.TAG_MODEL);
                line(text, R.string.lumia_viewer_info_camera, model);
                List<String> exposure = new ArrayList<>();
                double seconds = exif.getAttributeDouble(ExifInterface.TAG_EXPOSURE_TIME, 0);
                if (seconds > 0) {
                    exposure.add(seconds < 1 ? "1/" + Math.round(1 / seconds) + " s"
                            : String.format(Locale.getDefault(), "%.1f s", seconds));
                }
                double aperture = exif.getAttributeDouble(ExifInterface.TAG_F_NUMBER, 0);
                if (aperture > 0) exposure.add(String.format(Locale.getDefault(), "f/%.1f", aperture));
                int iso = exif.getAttributeInt(ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY, 0);
                if (iso > 0) exposure.add("ISO " + iso);
                line(text, R.string.lumia_viewer_info_exposure, String.join(" · ", exposure));
            } catch (Exception e) {
                Log.d(TAG, "No EXIF", e);
            }
        }
        return text.length() == 0 ? getString(R.string.lumia_review_open_failed) : text.toString().trim();
    }

    private void line(StringBuilder text, int label, String value) {
        if (value != null && !value.isEmpty()) text.append(getString(label)).append(": ").append(value).append('\n');
    }

    private static String value(Cursor c, String column) {
        int index = c.getColumnIndex(column);
        return index < 0 || c.isNull(index) ? null : c.getString(index);
    }

    private static long number(Cursor c, String column) {
        int index = c.getColumnIndex(column);
        return index < 0 || c.isNull(index) ? 0 : c.getLong(index);
    }

    // ---- delete ----

    @Override
    public void onDelete() {
        if (deleting != null || preparingDelete) return;
        stopVideo();
        unlockThen(() -> prepareDelete(current));
    }

    /** Looks up what else belongs to the photo, then asks. */
    private void prepareDelete(Item item) {
        preparingDelete = true;
        io.execute(() -> {
            String name = LumiaLivingViewerActivity.displayName(this, item.uri);
            Uri raw = null;
            try {
                raw = findRaw(item, name);
            } catch (RuntimeException e) {
                Log.w(TAG, "No RAW lookup", e);
            }
            File versions = LumiaRichNar.fileFor(this, name);
            final boolean rich = versions != null && versions.isFile();
            final Uri found = raw;
            main.post(() -> {
                preparingDelete = false;
                if (item == current && !isDestroyed() && !isFinishing()) confirmDelete(item, name, found, rich);
            });
        });
    }

    private void confirmDelete(Item item, String name, Uri raw, boolean rich) {
        StringBuilder text = new StringBuilder(getString(R.string.lumia_viewer_delete_text));
        if (rich) text.append("\n\n").append(getString(R.string.lumia_viewer_delete_rich));
        if (raw != null) text.append("\n\n").append(getString(R.string.lumia_viewer_delete_raw));
        List<ViewerModel.DeleteChoice> choices = ViewerModel.deleteChoices(raw != null);
        CharSequence[] labels = new CharSequence[choices.size()];
        Runnable[] actions = new Runnable[choices.size()];
        for (int i = 0; i < labels.length; i++) {
            boolean both = choices.get(i) == ViewerModel.DeleteChoice.PHOTO_AND_RAW;
            labels[i] = getText(both ? R.string.lumia_viewer_delete_photo_raw
                    : raw != null ? R.string.lumia_viewer_delete_photo_only : R.string.lumia_viewer_delete);
            actions[i] = () -> delete(item, name, both ? raw : null);
        }
        WinDialog.choose(this, getText(R.string.lumia_viewer_delete_title), text, labels, actions,
                getText(R.string.win_NLNokiaCameraCaptureCropCancelButtonText));
    }

    /** The DNG saved by this app beside a JPEG, or null. */
    private Uri findRaw(Item item, String name) {
        String[] names = ViewerModel.rawNames(name);
        if (item.id < 0 || names.length == 0 || !"image/jpeg".equals(item.mime)) return null;
        Uri files = MediaStore.Files.getContentUri("external");
        boolean scoped = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q;
        String folder = null;
        try (Cursor c = getContentResolver().query(files,
                new String[]{scoped ? "relative_path" : MediaStore.MediaColumns.DATA},
                MediaStore.MediaColumns._ID + "=?", new String[]{String.valueOf(item.id)}, null)) {
            if (c != null && c.moveToFirst()) folder = c.getString(0);
        }
        if (folder == null) return null;
        String where;
        String[] args;
        if (scoped) {
            where = MediaStore.MediaColumns.DISPLAY_NAME + " IN (?,?) AND relative_path=? AND owner_package_name=?";
            args = new String[]{names[0], names[1], folder, getPackageName()};
        } else {
            folder = folder.substring(0, folder.lastIndexOf('/') + 1);
            where = MediaStore.MediaColumns.DATA + " IN (?,?)";
            args = new String[]{folder + names[0], folder + names[1]};
        }
        try (Cursor c = getContentResolver().query(files, new String[]{MediaStore.MediaColumns._ID},
                where, args, null)) {
            return c != null && c.moveToFirst() ? ContentUris.withAppendedId(
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI, c.getLong(0)) : null;
        }
    }

    private void delete(Item item, String name, Uri raw) {
        if (MediaFinishing.isPending(item.uri.toString())) {
            // the background processing would rename its result over the deleted file
            WinNotice.show(this, getText(R.string.lumia_viewer_finishing));
            return;
        }
        deleting = item;
        deletingName = name;
        deletingRaw = raw;
        runDelete();
    }

    private void runDelete() {
        final Item item = deleting;
        final String name = deletingName;
        final Uri raw = deletingRaw;
        rollGeneration++; // a listing under way would bring the item back
        io.execute(() -> {
            boolean deleted = false;
            try {
                if (DocumentsContract.isDocumentUri(this, item.uri)) {
                    deleted = DocumentsContract.deleteDocument(getContentResolver(), item.uri);
                } else {
                    deleted = getContentResolver().delete(item.uri, null, null) > 0;
                }
            } catch (SecurityException e) {
                if (askSystem(item, e)) return; // another app owns the file: Android asks the user
                Log.w(TAG, "Delete refused", e);
            } catch (Exception e) {
                Log.w(TAG, "Delete failed", e);
            }
            final boolean done = deleted;
            if (done) deleteCompanions(name, raw); // here, so that a recreated screen loses nothing
            main.post(() -> {
                if (isDestroyed()) return;
                if (done) deleted();
                else deleteFailed();
            });
        });
    }

    private void deleteFailed() {
        deleting = null;
        deletingRaw = null;
        WinNotice.show(this, getText(R.string.lumia_viewer_delete_failed));
        loadRoll();
    }

    private boolean askSystem(Item item, SecurityException refused) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && item.id >= 0) {
                List<Uri> uris = new ArrayList<>();
                uris.add(item.uri);
                if (deletingRaw != null) uris.add(deletingRaw);
                PendingIntent request = MediaStore.createDeleteRequest(getContentResolver(), uris);
                ask(request.getIntentSender(), DELETE_GRANTED);
                return true;
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && refused instanceof RecoverableSecurityException) {
                ask(((RecoverableSecurityException) refused).getUserAction().getActionIntent().getIntentSender(),
                        DELETE_RETRY);
                return true;
            }
        } catch (RuntimeException e) {
            Log.w(TAG, "No delete request", e);
        }
        return false;
    }

    private void ask(IntentSender sender, int request) {
        main.post(() -> {
            if (isDestroyed()) return;
            try {
                askingSystem = true;
                startIntentSenderForResult(sender, request, null, 0, 0, 0);
            } catch (IntentSender.SendIntentException e) {
                Log.w(TAG, "No delete request", e);
                deleteFailed();
            }
        });
    }

    private void deleted() {
        Item item = deleting;
        deleting = null;
        deletingRaw = null;
        rollGeneration++;
        int index = -1;
        for (int i = 0; i < items.size(); i++) {
            Item listed = items.get(i);
            if (listed.uri.equals(item.uri) || (item.id >= 0 && listed.id == item.id)) index = i;
        }
        if (index >= 0) items.remove(index);
        adapter.notifyDataSetChanged();
        if (index >= 0 && !items.isEmpty()) {
            int next = ViewerModel.indexAfterDelete(index, items.size());
            pager.setCurrentItem(next, false);
            select(next);
        } else if (index >= 0 && rollLoaded) {
            finish();
        } else {
            loadRoll(); // recreated before the folder was listed again
        }
    }

    /** The versions archive and, if chosen, the RAW file of a deleted photo. */
    private void deleteCompanions(String name, Uri raw) {
        File versions = LumiaRichNar.fileFor(this, name);
        if (versions != null && versions.isFile() && !versions.delete()) Log.w(TAG, "Rich Capture archive left");
        if (raw == null) return;
        try {
            getContentResolver().delete(raw, null, null);
        } catch (RuntimeException e) {
            Log.w(TAG, "RAW not deleted", e);
            main.post(() -> {
                if (!isDestroyed()) WinNotice.show(this, getText(R.string.lumia_viewer_delete_failed));
            });
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == DELETE_GRANTED || request == DELETE_RETRY) {
            if (deleting == null) return;
            askingSystem = false;
            if (result != RESULT_OK) {
                deleting = null;
                deletingRaw = null;
                loadRoll();
            } else if (request == DELETE_RETRY) {
                runDelete();
            } else {
                // the RAW file, if chosen, went with the same system request
                final String name = deletingName;
                io.execute(() -> deleteCompanions(name, null));
                deleted();
            }
        } else if (request == TRIM && result == RESULT_OK && data != null && data.getData() != null) {
            current = new Item(data.getData(), "video/mp4"); // show the trimmed copy
            items.clear();
            items.add(current);
            adapter.notifyDataSetChanged();
            videoPosition = 0;
            setupCurrent(0);
            loadRoll();
        }
    }

    private int px(float epx) {
        return Math.round(Epx.px(this, epx));
    }
}
