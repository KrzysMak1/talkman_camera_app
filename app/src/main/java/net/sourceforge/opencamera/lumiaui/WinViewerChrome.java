// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import net.sourceforge.opencamera.R;

import java.util.List;

/** Everything drawn over the photo in the Windows Photos viewer (wp_ss_20261124_0063..0067): the top bar,
 *  the command bar with its expanded captions and menu, the video edit sheet, transport bar, play circle
 *  and the save/cancel bar of frame selection. Sizes are in epx measured on the 1440 px captures. */
@SuppressLint("ViewConstructor")
public final class WinViewerChrome extends FrameLayout {
    public interface Listener {
        void onAllPhotos();
        void onShare();
        void onEdit();
        void onDelete();
        void onMore();
        void onPlayPause();
        void onSeek(int milliseconds, boolean finished);
        void onSaveFrame();
        void onCancelFrame();
    }

    /** One line of the menu or of the edit sheet. */
    public static final class Row {
        final CharSequence label;
        final Runnable action;
        final WinIconView.Icon icon;
        final boolean separated;
        final boolean selected;

        public Row(CharSequence label, WinIconView.Icon icon, boolean separated, boolean selected,
                   Runnable action) {
            this.label = label;
            this.icon = icon;
            this.separated = separated;
            this.selected = selected;
            this.action = action;
        }
    }

    public enum Play { NONE, PLAY, PAUSE }

    private static final int TOP_BAR = 0xBF1F1F1F;
    private static final int BOTTOM_BAR = 0xCC000000;
    private static final int MENU = 0xFF2B2B2B;
    private static final int SHEET = 0xFF1F1F1F;
    private static final int LINE = 0xFF767676;
    private static final int SELECTED = 0xFF364EAA;
    private static final int ACCENT = 0xFF3E65FF;
    private static final int FADE_MS = 300; // PhotoCapturePreview.xaml Show/Hide storyboards.

    private final Listener listener;
    private final LinearLayout top;
    private final TextView finishing;
    private final LinearLayout frameBar;
    private final LinearLayout bottom;
    private final FrameLayout panel;
    private final LinearLayout transport;
    private final Slider slider;
    private final TextView elapsed, total;
    private final LinearLayout commands;
    private final View[] commandButtons = new View[3];
    private final TextView[] captions = new TextView[3];
    private final PlayCircle play;
    private boolean shown = true;
    private boolean video;
    private boolean frameMode;
    private Play playState = Play.NONE;

    public WinViewerChrome(Context context, Listener listener) {
        super(context);
        this.listener = listener;

        top = column(context);
        top.setBackgroundColor(TOP_BAR);
        LinearLayout all = new LinearLayout(context);
        all.setGravity(Gravity.CENTER_VERTICAL);
        all.setPadding(px(12), 0, px(12), 0);
        all.addView(new WinIconView(context, WinIconView.Icon.PICTURE, px(20)), px(20), px(20));
        TextView title = text(context.getString(R.string.lumia_viewer_all_photos), 15);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-2, -2);
        titleParams.leftMargin = px(12);
        all.addView(title, titleParams);
        all.setContentDescription(title.getText());
        all.setFocusable(true);
        all.setOnClickListener(v -> listener.onAllPhotos());
        top.addView(all, new LinearLayout.LayoutParams(-1, px(50)));
        finishing = text(context.getString(R.string.lumia_viewer_finishing), 15);
        finishing.setPadding(px(24), 0, px(24), 0);
        finishing.setAccessibilityLiveRegion(ACCESSIBILITY_LIVE_REGION_POLITE);
        finishing.setVisibility(GONE);
        top.addView(finishing, new LinearLayout.LayoutParams(-1, px(32)));
        addView(top, new LayoutParams(-1, -2, Gravity.TOP));

        frameBar = new LinearLayout(context);
        frameBar.setGravity(Gravity.END);
        frameBar.setBackgroundColor(SHEET);
        frameBar.addView(barButton(WinIconView.Icon.SAVE, R.string.lumia_trim_save,
                v -> listener.onSaveFrame()), px(69), -1);
        frameBar.addView(barButton(WinIconView.Icon.CLOSE, R.string.win_NLNokiaCameraCaptureCropCancelButtonText,
                v -> listener.onCancelFrame()), px(69), -1);
        frameBar.setPadding(0, 0, px(48), 0);
        frameBar.setVisibility(GONE);
        addView(frameBar, new LayoutParams(-1, px(48), Gravity.TOP));

        play = new PlayCircle(context);
        play.setOnClickListener(v -> listener.onPlayPause());
        play.setVisibility(GONE);
        addView(play, new LayoutParams(px(72), px(72), Gravity.CENTER));

        bottom = column(context);
        panel = new FrameLayout(context);
        bottom.addView(panel, new LinearLayout.LayoutParams(-1, 0, 1f));

        transport = column(context);
        transport.setBackgroundColor(TOP_BAR);
        transport.setPadding(px(12), 0, px(12), 0);
        slider = new Slider(context);
        transport.addView(slider, new LinearLayout.LayoutParams(-1, px(32)));
        LinearLayout times = new LinearLayout(context);
        elapsed = text(ViewerModel.time(0), 12);
        total = text(ViewerModel.time(0), 12);
        total.setGravity(Gravity.END);
        times.addView(elapsed, new LinearLayout.LayoutParams(0, -2, 1f));
        times.addView(total, new LinearLayout.LayoutParams(0, -2, 1f));
        transport.addView(times, new LinearLayout.LayoutParams(-1, px(17)));
        transport.setClickable(true);
        transport.setVisibility(GONE);
        bottom.addView(transport, new LinearLayout.LayoutParams(-1, -2));

        commands = new LinearLayout(context);
        commands.setGravity(Gravity.END);
        commands.setBackgroundColor(BOTTOM_BAR);
        commands.setClickable(true);
        WinIconView.Icon[] icons = {WinIconView.Icon.SHARE, WinIconView.Icon.EDIT, WinIconView.Icon.DELETE};
        int[] labels = {R.string.lumia_viewer_share, R.string.lumia_viewer_edit, R.string.lumia_viewer_delete};
        OnClickListener[] actions = {v -> listener.onShare(), v -> listener.onEdit(), v -> listener.onDelete()};
        for (int i = 0; i < 3; i++) {
            FrameLayout button = barButton(icons[i], labels[i], actions[i]);
            captions[i] = text(context.getString(labels[i]), 12);
            captions[i].setGravity(Gravity.CENTER_HORIZONTAL);
            captions[i].setSingleLine(true);
            captions[i].setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            LayoutParams captionParams = new LayoutParams(-1, -2, Gravity.TOP);
            captionParams.topMargin = px(39);
            button.addView(captions[i], captionParams);
            captions[i].setVisibility(GONE);
            commandButtons[i] = button;
            commands.addView(button, px(69), -1);
        }
        commands.addView(barButton(WinIconView.Icon.MORE, R.string.lumia_viewer_more,
                v -> listener.onMore()), px(48), -1);
        bottom.addView(commands, new LinearLayout.LayoutParams(-1, px(48)));
        LayoutParams bottomParams = new LayoutParams(-1, -1, Gravity.BOTTOM);
        bottomParams.topMargin = px(50);
        addView(bottom, bottomParams);
    }

    public boolean isChromeShown() {
        return shown;
    }

    /** True while the menu or the edit sheet is open. */
    public boolean isExpanded() {
        return panel.getChildCount() > 0;
    }

    public void setShown(boolean visible) {
        if (!visible) collapse();
        shown = visible;
        fade(top, visible && !frameMode);
        fade(bottom, visible || frameMode);
        updatePlay();
    }

    public void setFinishing(boolean active) {
        finishing.setVisibility(active ? VISIBLE : GONE);
        // wp_ss_20261124_0063: the commands stay visible but greyed while the photo is being finished.
        for (View button : commandButtons) {
            button.setEnabled(!active);
            button.setAlpha(active ? 0.4f : 1f);
        }
    }

    /** Open the "..." menu (captions under the commands, list above them). */
    public void showMenu(List<Row> rows) {
        collapse();
        for (TextView caption : captions) caption.setVisibility(VISIBLE);
        commands.getLayoutParams().height = px(60);
        commands.requestLayout();
        addPanel(rows, false);
    }

    /** The video edit sheet replaces the command bar (wp_ss_20261124_0066). */
    public void showSheet(List<Row> rows) {
        collapse();
        commands.setVisibility(GONE);
        transport.setVisibility(GONE);
        addPanel(rows, true);
    }

    public void collapse() {
        panel.removeAllViews();
        for (TextView caption : captions) caption.setVisibility(GONE);
        commands.getLayoutParams().height = px(48);
        commands.setVisibility(frameMode ? GONE : VISIBLE);
        transport.setVisibility(video || frameMode ? VISIBLE : GONE);
        commands.requestLayout();
    }

    private void addPanel(List<Row> rows, boolean sheet) {
        LinearLayout list = column(getContext());
        list.setClickable(true);
        list.setBackgroundColor(sheet ? SHEET : MENU);
        if (!sheet) list.addView(line(), new LinearLayout.LayoutParams(-1, Math.max(1, px(1))));
        list.setPadding(0, 0, 0, px(8));
        boolean first = true;
        for (Row row : rows) {
            if (row.separated && !first) {
                LinearLayout.LayoutParams separator = new LinearLayout.LayoutParams(-1, Math.max(1, px(1)));
                separator.setMargins(px(12), px(4), px(12), px(4));
                list.addView(line(), separator);
            }
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, px(sheet ? 63 : 44));
            if (first && !sheet) params.topMargin = px(8);
            list.addView(rowView(row, sheet), params);
            first = false;
        }
        ScrollView scroll = new ScrollView(getContext());
        scroll.addView(list);
        panel.addView(scroll, new LayoutParams(-1, -2, Gravity.BOTTOM));
        transport.setVisibility(GONE);
        updatePlay();
    }

    private View rowView(Row row, boolean sheet) {
        LinearLayout view = new LinearLayout(getContext());
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(px(12), 0, px(12), 0);
        if (row.selected) view.setBackgroundColor(SELECTED);
        if (row.icon != null) {
            WinIconView icon = new WinIconView(getContext(), row.icon, px(24));
            icon.setBackgroundColor(ACCENT);
            LinearLayout.LayoutParams iconParams = new LinearLayout.LayoutParams(px(32), px(32));
            iconParams.rightMargin = px(12);
            view.addView(icon, iconParams);
        }
        TextView label = text(row.label, 15);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        if (sheet) label.setTypeface(WinFonts.SEMIBOLD.get(getContext()));
        view.addView(label);
        view.setContentDescription(row.label);
        view.setSelected(row.selected);
        view.setFocusable(true);
        view.setOnClickListener(v -> {
            collapse();
            updatePlay();
            row.action.run();
        });
        return view;
    }

    private View line() {
        View line = new View(getContext());
        line.setBackgroundColor(LINE);
        return line;
    }

    public void setPlay(Play state) {
        playState = state;
        updatePlay();
    }

    private void updatePlay() {
        play.state = playState;
        play.setVisibility(playState == Play.NONE || frameMode || isExpanded() || (playState == Play.PAUSE && !shown)
                ? GONE : VISIBLE);
        play.setContentDescription(getContext().getString(playState == Play.PAUSE
                ? R.string.lumia_trim_pause : R.string.lumia_review_play));
        play.invalidate();
    }

    /** Show or hide the video seek bar. */
    public void setVideo(boolean video) {
        this.video = video;
        transport.setVisibility(video || frameMode ? VISIBLE : GONE);
    }

    public void setProgress(long position, long duration) {
        slider.set((int) position, (int) duration);
        elapsed.setText(ViewerModel.time(position));
        total.setText(ViewerModel.time(duration));
    }

    /** Frame selection: save and cancel on top, only the seek bar below (wp_ss_20261124_0067 layout). */
    public void setFrameMode(boolean active) {
        frameMode = active;
        collapse();
        frameBar.setVisibility(active ? VISIBLE : GONE);
        fade(top, !active && shown);
        fade(bottom, active || shown);
        updatePlay();
    }

    private void fade(View view, boolean visible) {
        view.animate().cancel();
        if (visible) {
            if (view.getVisibility() != VISIBLE) {
                view.setAlpha(0f);
                view.setVisibility(VISIBLE);
            }
            view.animate().alpha(1f).setDuration(FADE_MS).withEndAction(null);
        } else if (view.getVisibility() == VISIBLE) {
            view.animate().alpha(0f).setDuration(FADE_MS).withEndAction(() -> view.setVisibility(INVISIBLE));
        }
    }

    private FrameLayout barButton(WinIconView.Icon icon, int label, OnClickListener action) {
        FrameLayout button = new FrameLayout(getContext());
        LayoutParams params = new LayoutParams(-1, px(48), Gravity.TOP);
        button.addView(new WinIconView(getContext(), icon, px(20)), params);
        button.setContentDescription(getContext().getString(label));
        button.setFocusable(true);
        button.setOnClickListener(action);
        return button;
    }

    private static LinearLayout column(Context context) {
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(CharSequence content, float size) {
        TextView view = new TextView(getContext());
        view.setText(content);
        view.setTypeface(WinFonts.REGULAR.get(getContext()));
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), size));
        view.setTextColor(0xFFFFFFFF);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private int px(float epx) {
        return Math.round(Epx.px(getContext(), epx));
    }

    /** 2 epx track with a 24 epx accent thumb (wp_ss_20261124_0065). */
    private final class Slider extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int position, maximum;

        Slider(Context context) {
            super(context);
            setFocusable(true);
        }

        void set(int position, int maximum) {
            this.maximum = Math.max(0, maximum);
            this.position = Math.max(0, Math.min(position, this.maximum));
            invalidate();
        }

        @Override public CharSequence getAccessibilityClassName() {
            return android.widget.SeekBar.class.getName();
        }

        @Override protected void onDraw(Canvas canvas) {
            float y = getHeight() / 2f, radius = Epx.px(getContext(), 12), half = Epx.px(getContext(), 1);
            float x = radius + (maximum == 0 ? 0 : (getWidth() - 2 * radius) * (float) position / maximum);
            paint.setColor(0xFFF2F2F2);
            canvas.drawRect(0, y - half, getWidth(), y + half, paint);
            paint.setColor(ACCENT);
            canvas.drawRect(0, y - half, x, y + half, paint);
            canvas.drawCircle(x, y, radius, paint);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override public boolean onTouchEvent(MotionEvent event) {
            float radius = Epx.px(getContext(), 12);
            float fraction = Math.max(0, Math.min(1, (event.getX() - radius) / Math.max(1, getWidth() - 2 * radius)));
            int value = Math.round(fraction * maximum);
            getParent().requestDisallowInterceptTouchEvent(true);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_MOVE:
                    listener.onSeek(value, false);
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    listener.onSeek(value, true);
                    return true;
                default:
                    return false;
            }
        }
    }

    /** Dark disc with an outlined triangle, 72 epx (wp_ss_20261124_0065). */
    private static final class PlayCircle extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        Play state = Play.PLAY;

        PlayCircle(Context context) {
            super(context);
            setFocusable(true);
        }

        @Override public CharSequence getAccessibilityClassName() {
            return "android.widget.Button";
        }

        @Override protected void onDraw(Canvas canvas) {
            float k = getWidth() / 72f;
            canvas.scale(k, k);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(isPressed() ? 0xCC000000 : 0x8C000000);
            canvas.drawCircle(36, 36, 36, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2.5f);
            paint.setColor(0xFFFFFFFF);
            path.rewind();
            if (state == Play.PAUSE) {
                path.moveTo(30, 23); path.lineTo(30, 49);
                path.moveTo(42, 23); path.lineTo(42, 49);
            } else {
                path.moveTo(29.5f, 22); path.lineTo(49.5f, 36); path.lineTo(29.5f, 50); path.close();
            }
            canvas.drawPath(path, paint);
        }

        @Override protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }
}
