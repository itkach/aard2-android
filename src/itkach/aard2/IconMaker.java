package itkach.aard2;

import android.content.Context;
import androidx.core.content.ContextCompat;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.util.TypedValue;
import android.view.Gravity;

import com.kazy.fontdrawable.FontDrawable;


class IconMaker {

    // Phosphor ships each weight (regular = outline, fill = filled, ...) as a
    // separate font file, all sharing one codepoint per icon - so a Glyph
    // carries which file it comes from, not just the character. Everything uses
    // the outline (regular) weight; only the filled bookmark that marks a
    // bookmarked article and the warning badge (see textWithWarning) use
    // fill. Each asset is a subset built with fonttools
    // (pyftsubset) holding just the glyphs used below, not Phosphor's full
    // ~2000-icon set (that's why phosphor-regular.ttf is ~7KB and
    // phosphor-fill.ttf under 1KB) - regenerate with ./d mk-phosphor, which
    // documents the name-to-codepoint mapping. Codepoints are in Phosphor's
    // private-use range (U+E000+), written as unicode char escapes since the
    // glyphs don't render as source text.
    private static final String FONT_REGULAR = "phosphor-regular.ttf";
    private static final String FONT_FILL = "phosphor-fill.ttf";

    static final class Glyph {
        final char code;
        final String font;
        private Glyph(char code, String font) {
            this.code = code;
            this.font = font;
        }
    }

    private static Glyph regular(char code) {
        return new Glyph(code, FONT_REGULAR);
    }

    private static Glyph fill(char code) {
        return new Glyph(code, FONT_FILL);
    }

    static final Glyph IC_SEARCH = regular('\ue30c');        // magnifying-glass
    static final Glyph IC_BOOKMARK = fill('\ue0ea');         // bookmark-simple (filled)
    static final Glyph IC_BOOKMARK_O = regular('\ue0ea');    // bookmark-simple (outline)
    static final Glyph IC_HISTORY = regular('\ue1a0');       // clock-counter-clockwise
    static final Glyph IC_DICTIONARY = regular('\ue0e2');    // book
    static final Glyph IC_SETTINGS = regular('\ue270');      // gear
    static final Glyph IC_FILTER = regular('\ue266');        // funnel
    static final Glyph IC_SORT_DESC = regular('\ue446');     // sort-descending
    static final Glyph IC_SORT_ASC = regular('\ue444');      // sort-ascending
    static final Glyph IC_CLOCK = regular('\ue19a');         // clock
    static final Glyph IC_SORT_NAME = regular('\ue6ee');     // text-aa (sort by title)
    static final Glyph IC_TRASH = regular('\ue4a6');         // trash
    static final Glyph IC_LICENSE = regular('\ue0b4');       // bank
    static final Glyph IC_EXTERNAL_LINK = regular('\ue5de'); // arrow-square-out
    static final Glyph IC_FILE = regular('\ue230');          // file
    static final Glyph IC_ERROR = regular('\ue4e0');         // warning
    static final Glyph IC_ERROR_FILL = fill('\ue4e0');       // warning (filled, for a badge)
    static final Glyph IC_COPYRIGHT = regular('\ue54a');     // copyright
    static final Glyph IC_URI = regular('\ue23e');           // fingerprint (dictionary uri)
    static final Glyph IC_CHECK_SQUARE = regular('\ue186');  // check-square (checked box)
    static final Glyph IC_SQUARE = regular('\ue45e');        // square (empty box)
    static final Glyph IC_ADD = regular('\ue3d4');           // plus
    static final Glyph IC_ANGLE_UP = regular('\ue13c');      // caret-up
    static final Glyph IC_ANGLE_DOWN = regular('\ue136');    // caret-down
    static final Glyph IC_BAN = regular('\ue3de');           // prohibit
    static final Glyph IC_RANDOM = regular('\ue1ee');        // dice-five
    static final Glyph IC_DRAG_HANDLE = regular('\ueae2');   // dots-six-vertical (drag-to-reorder handle)
    static final Glyph IC_COMPRESS = regular('\ue1ce');      // corners-in (exit full screen)
    static final Glyph IC_EXPAND = regular('\ue1d0');        // corners-out (enter full screen)
    static final Glyph IC_FOLDER_OPEN = regular('\ue256');   // folder-open (open dictionary file)
    static final Glyph IC_CLOSE = regular('\ue4f6');         // x (close/remove dictionary)
    static final Glyph IC_PLAY = regular('\ue3d0');          // play (read aloud)
    static final Glyph IC_PAUSE = regular('\ue39e');         // pause
    static final Glyph IC_SKIP_BACK = regular('\ue5a4');     // skip-back (previous paragraph)
    static final Glyph IC_SKIP_FORWARD = regular('\ue5a6');  // skip-forward (next paragraph)
    static final Glyph IC_RETURN = regular('\ue08a');        // arrow-u-up-left (back to what's being read)

    static FontDrawable make(Context context, Glyph g, int sizeDp, int color) {
        FontDrawable drawable = new FontDrawable.Builder(context, g.code, g.font)
                .setSizeDp(sizeDp)
                .setColor(color)
                .build();
        return drawable;
    }

    // Resolves a theme attribute (framework or library) to an actual color,
    // so icon color follows the active theme (light/dark, or whatever brand
    // color it's set to) instead of a color resource baked in ahead of time.
    static int resolveThemeColor(Context context, int attrId, int fallbackColor) {
        TypedValue typedValue = new TypedValue();
        boolean wasResolved = context.getTheme().resolveAttribute(attrId, typedValue, true);
        if (wasResolved) {
            return ContextCompat.getColor(context, typedValue.resourceId);
        }
        return fallbackColor;
    }

    // Bottom-navigation icon. The selected destination is drawn in the brand
    // colour (colorPrimary), the rest in the muted textColorSecondary (the
    // framework's own "de-emphasized icon" role, which follows the theme and,
    // on Android 12+, the system's per-wallpaper dynamic color). The colour is
    // chosen here rather than via itemIconTint because the FontDrawable this
    // produces doesn't honour a tint list. Size follows the bar's itemIconSize,
    // so the glyph size passed to make() is just its intrinsic bound.
    static FontDrawable tab(Context context, Glyph g, boolean selected) {
        int attr = selected
                ? androidx.appcompat.R.attr.colorPrimary
                : android.R.attr.textColorSecondary;
        int fallback = selected ? 0xff0099cc : 0xff888888;
        return make(context, g, 24, resolveThemeColor(context, attr, fallback));
    }

    // Content-area accent icons - tied to the theme's brand color (colorPrimary)
    // so they stay consistent with the rest of the UI instead of a separate
    // hardcoded accent.
    static FontDrawable list(Context context, Glyph g) {
        int color = resolveThemeColor(context, androidx.appcompat.R.attr.colorPrimary, 0xff0099cc);
        return make(context, g, 26, color);
    }

    // Secondary row actions (a dictionary row's forget/trash) - deliberately
    // smaller and in the muted secondary text color so they recede behind the
    // dictionary name and its on/off toggle rather than competing with them the
    // way full-size colorPrimary list() icons do.
    static FontDrawable rowAction(Context context, Glyph g) {
        int color = resolveThemeColor(context, android.R.attr.textColorSecondary, 0xff888888);
        return make(context, g, 18, color);
    }

    // The expand/collapse chevron is a passive disclosure affordance, not an
    // action - smaller still and in the faint hint colour so it recedes further
    // than the row's actual actions (trash) instead of reading as a button.
    static FontDrawable chevron(Context context, Glyph g) {
        int color = resolveThemeColor(context, android.R.attr.textColorHint, 0xffaaaaaa);
        return make(context, g, 13, color);
    }

    // These icons are drawn directly in a Toolbar (bookmark toggle, etc.), so
    // they need to contrast with colorPrimary the same way the Toolbar's own
    // title text does - hence the theme's colorOnPrimary (below), not a fixed
    // colour.
    static FontDrawable actionBar(Context context, Glyph g) {
        // 20dp (not the framework action icon's nominal 24dp): the glyphs carry
        // little built-in padding, so they read larger at equal size - 20dp
        // brings them into line with the framework overflow "⋮" they sit next to.
        return actionBar(context, g, 20);
    }

    // Same colorOnPrimary tint as the standard app-bar icon, at a caller-chosen
    // size - the find bar's up/down carets use a slightly smaller glyph so they
    // don't read as heavy next to the find field.
    static FontDrawable actionBar(Context context, Glyph g, int sizeDp) {
        int color = resolveThemeColor(context, com.google.android.material.R.attr.colorOnPrimary, 0xff000000);
        return make(context, g, sizeDp, color);
    }

    // Contextual-action-bar (multi-select) icons. The CAB carries the same
    // colorPrimary background as the Toolbar (see Widget.Aard2.ActionMode), so its
    // icons take the Toolbar's colorOnPrimary tint too - matching the CAB's own
    // title and close-button colour on the blue bar.
    static FontDrawable actionMode(Context context, Glyph g) {
        int color = resolveThemeColor(context, com.google.android.material.R.attr.colorOnPrimary, 0xff000000);
        // Same 20dp as the main Toolbar's actionBar() icons so the CAB matches
        // the regular toolbar rather than looking oversized next to it.
        return make(context, g, 20, color);
    }

    static FontDrawable text(Context context, Glyph g) {
        int color = resolveThemeColor(context, android.R.attr.textColorSecondary, 0xff888888);
        return make(context, g, 16, color);
    }

    // colorError is Material's own dynamic-color-aware error role, so the icon
    // tracks the active theme.
    static FontDrawable errorText(Context context, Glyph g) {
        int color = resolveThemeColor(context, androidx.appcompat.R.attr.colorError, 0xffcc0000);
        return make(context, g, 16, color);
    }

    // How far the badge of textWithWarning sticks out past the icon, to the
    // right.
    static final int BADGE_OVERHANG_DP = 3;

    // A text() icon with a filled warning on its top-right corner, like a
    // badge on an app icon: in the error color, sticking out to the right of
    // the icon (so the drawable is BADGE_OVERHANG_DP wider; it's as tall as
    // the icon, which sits on the text's baseline), on a disc of the
    // background color that sets it off from the icon's lines.
    static Drawable textWithWarning(Context context, Glyph g) {
        int badgeDp = 8;
        int discDp = 10;
        int background = resolveThemeColor(context, android.R.attr.colorBackground, 0xffffffff);
        int error = resolveThemeColor(context, androidx.appcompat.R.attr.colorError, 0xffcc0000);
        GradientDrawable disc = new GradientDrawable();
        disc.setShape(GradientDrawable.OVAL);
        disc.setColor(background);
        LayerDrawable badged = new LayerDrawable(new Drawable[] {
                text(context, g), disc, make(context, IC_ERROR_FILL, badgeDp, error)});
        int overhang = px(context, BADGE_OVERHANG_DP);
        badged.setLayerInsetRight(0, overhang);
        int discPx = px(context, discDp);
        badged.setLayerSize(1, discPx, discPx);
        badged.setLayerGravity(1, Gravity.TOP | Gravity.RIGHT);
        int badgeInset = (discPx - px(context, badgeDp)) / 2;
        badged.setLayerGravity(2, Gravity.TOP | Gravity.RIGHT);
        badged.setLayerInsetTop(2, badgeInset);
        badged.setLayerInsetRight(2, badgeInset);
        return badged;
    }

    static int px(Context context, int dp) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, dp,
                context.getResources().getDisplayMetrics()));
    }

    // Placeholder icon for an empty list (e.g. "no bookmarks yet") -
    // textColorHint is the framework's own role for exactly this kind of
    // de-emphasized, content-absent state.
    static FontDrawable emptyView(Context context, Glyph g) {
        int color = resolveThemeColor(context, android.R.attr.textColorHint, 0xffcccccc);
        return make(context, g, 52, color);
    }

}
