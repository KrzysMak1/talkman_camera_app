// SPDX-License-Identifier: GPL-3.0-or-later
package net.sourceforge.opencamera.lumiaui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;
import java.util.function.IntConsumer;

/** Windows Camera settings panel (SettingsControl), laid out from text baselines measured on wp_ss_20261120_0001
 *  and _0002 (1440x2560, 1 epx = 4 px; Segoe UI cap height = 0.7 em):
 *  header "USTAWIENIA" SemiLight 23.5, baseline 41 epx from the top; body/labels Regular 15, line height 20;
 *  descriptions opaque #999999; links #3E65FF underlined; section headings SemiLight 23.5;
 *  combo box 336 x 32 at x = 12 with a 2 epx border at 40% white (114,112,112), value text at x = 24.5 with its
 *  baseline 20.75 below the box top, chevron (Segoe MDL2 E70D) right edge 10.75 inside; toggle track 44 x 20 at
 *  x = 12 (wp_ss_0002 (48,1104)-(223,1183)), state text at x = 68. Gaps between consecutive elements are listed in
 *  gap(). Landscape: the panel is 320 epx wide on the right (wp_ss_20261124_0051). */
final class WinSettingsView extends ScrollView {
    static final int CONTROL_GAP = 16; // kept for the activity's call sites (ignored: gaps come from gap())
    private static final float MARGIN = 12;
    private static final float TEXT = 15;
    private static final float LINE = 20;
    private static final float HEADING = 23.5f;
    private static final int DESCRIPTION = 0xFF999999;
    private static final int LINK = 0xFF3E65FF;
    private static final int BORDER = 0x66FFFFFF;
    private static final int TOGGLE = 0xCCFFFFFF;
    // wp_ss_20261124_0052: clipped white 255 becomes 51 in portrait; _20261120_0017 -> _0018 ratio 0.197.
    // Landscape: wp_ss_20261124_0051.
    private static final int PANEL_BACKGROUND = 0xCC000000;
    private static final float VIDEO_LIST_MAX_HEIGHT = 434f; // wp_ss_20261124_0053
    private static final int LIST_BORDER_COLOR = 0xFF767676; // wp_ss_20261120_0006 and 20261124_0053
    private static final float VIDEO_LIST_TOP_PADDING = 23f; // wp_ss_20261124_0053, including border
    private static final float VIDEO_LIST_BOTTOM_PADDING = 15f; // wp_ss_20261124_0053, including border

    private enum Kind { TOP, HEADER, TEXT, LINK, LABEL, COMBO, TOGGLE, HEADING, BUTTON }

    private final LinearLayout stack;
    private Kind last = Kind.TOP;
    private int lastDescent;
    private PopupWindow popup;

    WinSettingsView(Context context) {
        super(context);
        setFillViewport(true);
        setVerticalScrollBarEnabled(false);
        setBackgroundColor(PANEL_BACKGROUND);
        stack = new LinearLayout(context);
        stack.setOrientation(LinearLayout.VERTICAL);
        int m = px(MARGIN);
        stack.setPadding(m, 0, m, px(48)); // SettingsControl stack margin 12,6,12,48
        addView(stack, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));
        header(context.getString(net.sourceforge.opencamera.R.string.win_NLNokiaCameraMenuSettingsLabelText));
    }

    private int px(float epx) {
        return Math.round(Epx.px(getContext(), epx));
    }

    void restoreScroll(int y) {
        addOnLayoutChangeListener(new OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                                int oldLeft, int oldTop, int oldRight, int oldBottom) {
                view.removeOnLayoutChangeListener(this);
                scrollTo(0, y);
            }
        });
    }

    int scrollPosition() {
        return getScrollY();
    }

    /** Distance (epx) from the previous element's anchor (last baseline, or bottom of a box) to the next
     *  element's first baseline (or top of a box), measured on wp_ss_20261120_0001/0002. */
    private static float gap(Kind previous, Kind next) {
        switch (next) {
            case HEADER: return 41;
            case HEADING: return previous == Kind.TOGGLE ? 69 : 59;
            case LINK: return 28; // link "W" baseline 151 epx (wp_ss_0001 y=604)
            case COMBO: return 12.5f;
            case TOGGLE: return 14;
            case BUTTON: return 34;
            case LABEL:
                switch (previous) {
                    case HEADING: return 34.5f;
                    case LINK: return 35.5f;
                    case TOGGLE: return 46;
                    case TEXT: return 40.25f;
                    case HEADER: return 42;
                    default: return 35.5f; // after a combo box
                }
            case TEXT:
            default:
                switch (previous) {
                    case COMBO: return 27.75f;
                    case HEADER: return 42;
                    case LABEL: return 20.5f;
                    case TOGGLE: return 35.5f;
                    default: return LINE;
                }
        }
    }

    private TextView text(CharSequence content, WinFonts face, float size, int colour, Kind kind) {
        TextView view = new TextView(getContext());
        view.setText(content);
        view.setTypeface(face.get(getContext()));
        view.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), size));
        view.setTextColor(colour);
        view.setIncludeFontPadding(false);
        Paint.FontMetricsInt metrics = new Paint.FontMetricsInt();
        int fontHeight = view.getPaint().getFontMetricsInt(metrics);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            view.setLineHeight(px(LINE));
        } else {
            view.setLineSpacing(px(LINE) - fontHeight, 1f);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT);
        params.topMargin = WinSettingsLayout.gapFromViewBottom(px(gap(last, kind)), lastDescent)
                + metrics.ascent;
        stack.addView(view, params);
        lastDescent = metrics.descent;
        last = kind;
        return view;
    }

    private int topGap(Kind next) {
        return WinSettingsLayout.gapFromViewBottom(px(gap(last, next)), lastDescent);
    }

    private void header(String label) {
        TextView title = text(label.toUpperCase(), WinFonts.SEMILIGHT, HEADING, 0xFFFFFFFF, Kind.HEADER);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { // review 23.11 #3
            title.setAccessibilityHeading(true);
        }
    }

    void heading(CharSequence label) {
        TextView title = text(label, WinFonts.SEMILIGHT, HEADING, 0xFFFFFFFF, Kind.HEADING);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) { // review 23.11 #3
            title.setAccessibilityHeading(true);
        }
    }

    /** top/bottom are ignored: spacing follows the measured Windows layout. */
    void body(CharSequence label, int top, int bottom, boolean secondary, boolean emphasized) {
        text(label, WinFonts.REGULAR, TEXT, secondary ? DESCRIPTION : 0xFFFFFFFF, Kind.TEXT);
    }

    void link(String label, View.OnClickListener action) {
        TextView link = text(label, WinFonts.REGULAR, TEXT, LINK, Kind.LINK);
        link.setPaintFlags(link.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        link.setOnClickListener(action);
    }

    void button(String label, int top, int bottom, View.OnClickListener action) {
        // Windows Button: 32 epx high, 20% white fill, Regular 15 (estimate; no full-resolution capture yet)
        TextView button = new TextView(getContext());
        button.setText(label);
        button.setTypeface(WinFonts.REGULAR.get(getContext()));
        button.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), TEXT));
        button.setTextColor(0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setPadding(px(12), 0, px(12), 0);
        button.setBackgroundColor(0x33FFFFFF);
        button.setOnClickListener(action);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, px(32));
        params.topMargin = topGap(Kind.BUTTON) - px(LINE);
        stack.addView(button, params);
        last = Kind.BUTTON;
        lastDescent = 0;
    }

    void combo(String label, int top, String selected, List<String> labels, int index, IntConsumer choose) {
        combo(label, selected, labels, index, choose, false);
    }

    void videoResolutionCombo(String label, String selected, List<String> labels, int index, IntConsumer choose) {
        combo(label, selected, labels, index, choose, true);
    }

    private void combo(String label, String selected, List<String> labels, int index, IntConsumer choose,
                       boolean videoResolution) {
        text(label, WinFonts.REGULAR, TEXT, 0xFFFFFFFF, Kind.LABEL);
        ComboBox box = new ComboBox(getContext(), selected);
        box.setContentDescription(label + ", " + selected);
        box.setOnClickListener(v -> openList(box, labels, index, choose, videoResolution));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, px(32));
        params.topMargin = topGap(Kind.COMBO);
        stack.addView(box, params);
        last = Kind.COMBO;
        lastDescent = 0;
    }

    void toggle(String label, String description, int top, boolean checked, String on, String off,
                CompoundButton.OnCheckedChangeListener change) {
        text(label, WinFonts.REGULAR, TEXT, 0xFFFFFFFF, Kind.LABEL);
        if (description != null) {
            text(description, WinFonts.REGULAR, TEXT, DESCRIPTION, Kind.TEXT);
        }
        ToggleRow row = new ToggleRow(getContext(), checked, on, off);
        row.setContentDescription(label);
        row.setOnClickListener(v -> {
            row.checked = !row.checked;
            row.invalidate();
            if (change != null) change.onCheckedChanged(null, row.checked);
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, px(20));
        params.topMargin = topGap(Kind.TOGGLE);
        stack.addView(row, params);
        last = Kind.TOGGLE;
        lastDescent = 0;
    }

    /** Generic list chooser (links such as save location): the same Windows list popup, anchored at the top. */
    void choices(String label, List<String> options, int selected, IntConsumer choose) {
        openList(this, options, selected, choose, false);
    }

    /** ComboBox drop-down (wp_ss_20261120_0006): #2B2B2B panel over the box width, 44 epx rows, 8 epx padding,
     *  selected row #364EAA, placed so the selected row covers the box. */
    private void openList(View anchor, List<String> options, int selected, IntConsumer choose,
                          boolean videoResolution) {
        dismissPopup();
        int topPadding = px(videoResolution ? VIDEO_LIST_TOP_PADDING : 8);
        int bottomPadding = px(videoResolution ? VIDEO_LIST_BOTTOM_PADDING : 8);
        int rowHeight = px(44);
        int width = anchor == this ? getWidth() - 2 * px(MARGIN) : anchor.getWidth();
        // review 23.11 #15: Keep long lists within the visible window and scroll to the selection.
        Rect visibleFrame = new Rect();
        anchor.getWindowVisibleDisplayFrame(visibleFrame);
        int maxHeight = videoResolution ? Math.min(px(VIDEO_LIST_MAX_HEIGHT), visibleFrame.height())
                : visibleFrame.height();
        if (options.isEmpty() || width <= 0 || maxHeight <= 0 || rowHeight <= 0) {
            return;
        }
        WinSettingsLayout.Popup layout = new WinSettingsLayout.Popup(
                options.size(), selected, rowHeight, topPadding, bottomPadding, maxHeight);
        View content = layout.loops
                ? loopingList(options, selected, choose, rowHeight, layout.scroll - topPadding)
                : shortList(options, selected, choose, rowHeight, topPadding, bottomPadding);
        GradientDrawable border = new GradientDrawable();
        border.setColor(0);
        border.setStroke(px(1), LIST_BORDER_COLOR);
        FrameLayout frame = new FrameLayout(getContext());
        frame.addView(content, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        frame.setForeground(border);
        content = frame;
        popup = new PopupWindow(content, width, layout.height, true);
        popup.setBackgroundDrawable(new ColorDrawable(0));
        popup.setOutsideTouchable(true);
        int[] at = new int[2];
        anchor.getLocationOnScreen(at);
        int anchorY = at[1] - visibleFrame.top;
        int y = layout.top(anchor == this ? anchorY + px(60) : anchorY + anchor.getHeight() / 2
                - layout.selectedCenter + layout.scroll, visibleFrame.height());
        int x = at[0] - visibleFrame.left + (anchor == this ? px(MARGIN) : 0);
        popup.showAtLocation(this, Gravity.TOP | Gravity.LEFT, x, y);
    }

    private TextView popupRow() {
        TextView row = new TextView(getContext());
        row.setTypeface(WinFonts.REGULAR.get(getContext()));
        row.setTextSize(TypedValue.COMPLEX_UNIT_PX, Epx.px(getContext(), TEXT));
        row.setTextColor(0xFFFFFFFF);
        row.setGravity(Gravity.TOP);
        row.setSingleLine(true);
        row.setIncludeFontPadding(false);
        row.setPadding(px(12.5f), px(27.5f) + row.getPaint().getFontMetricsInt().ascent, px(12), 0);
        row.setEllipsize(TextUtils.TruncateAt.END);
        return row;
    }

    private View shortList(List<String> options, int selected, IntConsumer choose,
                           int rowHeight, int topPadding, int bottomPadding) {
        LinearLayout list = new LinearLayout(getContext());
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, topPadding, 0, bottomPadding);
        list.setBackgroundColor(WinSettingsLayout.POPUP_COLOR);
        for (int i = 0; i < options.size(); i++) {
            final int index = i;
            TextView row = popupRow();
            row.setText(options.get(i));
            row.setBackgroundColor(WinSettingsLayout.rowColor(i, selected));
            row.setSelected(i == selected);
            row.setOnClickListener(v -> {
                dismissPopup();
                choose.accept(index);
            });
            list.addView(row, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, rowHeight));
        }
        return list;
    }

    private View loopingList(List<String> options, int selected, IntConsumer choose,
                             int rowHeight, int offset) {
        int itemCount = options.size();
        int slotsPerCycle = itemCount + 1; // wp_ss_20261120_0011/0013: 88 epx pitch across the seam.
        // ListView handles touch, fling, and row recycling. Rebase by whole cycles at rest.
        int middle = 1000 * slotsPerCycle;
        ListView list = new ListView(getContext());
        list.setBackgroundColor(WinSettingsLayout.POPUP_COLOR);
        list.setDivider(null);
        list.setDividerHeight(0);
        list.setPadding(0, 0, 0, 0);
        list.setSelector(new ColorDrawable(0));
        list.setVerticalScrollBarEnabled(false);
        list.setOverScrollMode(View.OVER_SCROLL_NEVER);
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return 2 * middle + slotsPerCycle; }

            @Override public String getItem(int position) {
                int index = WinSettingsLoop.itemIndex(position, itemCount);
                return index < 0 ? null : options.get(index);
            }

            @Override public long getItemId(int position) { return position; }

            @Override public boolean areAllItemsEnabled() { return false; }

            @Override public boolean isEnabled(int position) {
                return WinSettingsLoop.itemIndex(position, itemCount) >= 0;
            }

            @Override public View getView(int position, View convertView, ViewGroup parent) {
                TextView row = convertView == null ? popupRow() : (TextView) convertView;
                row.setLayoutParams(new AbsListView.LayoutParams(LayoutParams.MATCH_PARENT, rowHeight));
                int index = WinSettingsLoop.itemIndex(position, itemCount);
                row.setText(getItem(position));
                row.setBackgroundColor(WinSettingsLayout.rowColor(index, selected));
                row.setSelected(index >= 0 && index == selected);
                row.setImportantForAccessibility(index < 0 ? IMPORTANT_FOR_ACCESSIBILITY_NO
                        : IMPORTANT_FOR_ACCESSIBILITY_AUTO);
                return row;
            }
        });
        list.setOnItemClickListener((parent, row, position, id) -> {
            int index = WinSettingsLoop.itemIndex(position, itemCount);
            if (index >= 0) {
                dismissPopup();
                choose.accept(index);
            }
        });
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                int first = list.getFirstVisiblePosition();
                View firstRow = list.getChildAt(0);
                if (state == SCROLL_STATE_IDLE && firstRow != null && Math.abs(first - middle) > middle / 2) {
                    positionLoop(list, middle + Math.floorMod(first, slotsPerCycle), firstRow.getTop(),
                            itemCount, rowHeight);
                }
            }

            @Override public void onScroll(AbsListView view, int first, int visible, int total) {}
        });
        positionLoop(list, middle + WinSettingsLoop.slotAtOffset(offset, rowHeight),
                WinSettingsLoop.rowTopAtOffset(offset, rowHeight), itemCount, rowHeight);
        return list;
    }

    private static void positionLoop(ListView list, int slot, int top, int itemCount, int rowHeight) {
        // ListView can skip disabled rows when setting selection. Anchor on the row after the gap.
        if (WinSettingsLoop.itemIndex(slot, itemCount) < 0) {
            slot++;
            top += rowHeight;
        }
        list.setSelectionFromTop(slot, top);
    }

    void dismissPopup() {
        if (popup != null) {
            popup.dismiss();
            popup = null;
        }
    }

    /** Windows ComboBox closed state. */
    private static final class ComboBox extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final String value;

        ComboBox(Context context, String value) {
            super(context);
            this.value = value;
            setFocusable(true);
            setBackground(new GradientDrawable());
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return Button.class.getName();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float k = Epx.px(getContext(), 1);
            float w = getWidth(), h = getHeight();
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(2 * k);
            paint.setColor(isPressed() ? 0x99FFFFFF : BORDER);
            canvas.drawRect(k, k, w - k, h - k, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            paint.setTypeface(WinFonts.REGULAR.get(getContext()));
            paint.setTextSize(TEXT * k);
            float textX = 12.5f * k; // 24.5 epx from the screen edge, box at 12
            float available = w - textX - 34 * k;
            CharSequence shown = TextUtils.ellipsize(value, new android.text.TextPaint(paint), available, TextUtils.TruncateAt.END);
            canvas.drawText(shown.toString(), textX, 20.75f * k, paint);
            paint.setTypeface(WinFonts.MDL2.get(getContext()));
            paint.setTextSize(12 * k);
            String chevron = WinFonts.glyph(WinFonts.MDL2, ""); // Segoe MDL2 ChevronDown
            float cw = paint.measureText(chevron);
            canvas.drawText(chevron, w - 10.75f * k - cw, 20.75f * k, paint);
        }

        @Override
        protected void drawableStateChanged() {
            super.drawableStateChanged();
            invalidate();
        }
    }

    /** Windows ToggleSwitch: 44 x 20 track, 10 epx knob; off = 2 epx light outline, on = accent fill. */
    private static final class ToggleRow extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF track = new RectF();
        private final String on, off;
        boolean checked;

        ToggleRow(Context context, boolean checked, String on, String off) {
            super(context);
            this.checked = checked;
            this.on = on;
            this.off = off;
            setFocusable(true);
        }

        @Override
        public CharSequence getAccessibilityClassName() {
            return android.widget.Switch.class.getName();
        }

        @Override
        public void onInitializeAccessibilityNodeInfo(android.view.accessibility.AccessibilityNodeInfo info) {
            super.onInitializeAccessibilityNodeInfo(info);
            info.setCheckable(true);
            info.setChecked(checked);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float k = Epx.px(getContext(), 1);
            track.set(k, k, 43 * k, 19 * k);
            if (checked) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(LINK);
                canvas.drawRoundRect(0, 0, 44 * k, 20 * k, 10 * k, 10 * k, paint);
                paint.setColor(0xFFFFFFFF);
                canvas.drawCircle(34 * k, 10 * k, 5 * k, paint);
            } else {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(2 * k);
                paint.setColor(TOGGLE);
                canvas.drawRoundRect(track, 9 * k, 9 * k, paint);
                paint.setStyle(Paint.Style.FILL);
                canvas.drawCircle(10 * k, 10 * k, 5 * k, paint);
            }
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFFFFFFF);
            paint.setTypeface(WinFonts.REGULAR.get(getContext()));
            paint.setTextSize(TEXT * k);
            canvas.drawText(checked ? on : off, 56 * k, 15.25f * k, paint); // x 68 epx from the screen edge
        }
    }
}
