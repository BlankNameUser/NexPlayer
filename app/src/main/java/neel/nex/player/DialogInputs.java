package neel.nex.player;

import android.content.Context;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;

/**
 * Visual styling for EditTexts created in code for dialogs (sign-in,
 * share name, sleep timer, jump to time). A bare {@code new EditText}
 * gets the stock underline field, which clashes with every designed
 * field in the app; this applies the existing NexInput look instead:
 * the r14 input_bg box (nexCard fill, divider stroke, 2dp accent
 * stroke while focused), 48dp tall, 14dp side padding, 15sp nexText
 * with a nexText2 hint. Colours resolve through the host activity's
 * theme, so White, Dark, Dimm and the dark player dialogs all read
 * correctly. Styling only — it never touches input type, single-line
 * or transformation, so password masking order is unaffected.
 */
final class DialogInputs {
    private DialogInputs() {}

    /** Apply the NexInput look to a code-created dialog field. */
    static void style(EditText et) {
        Context ctx = et.getContext();
        et.setBackgroundResource(R.drawable.input_bg);
        et.setMinHeight(dp(ctx, 48));
        et.setPaddingRelative(dp(ctx, 14), 0, dp(ctx, 14), 0);
        et.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        et.setTextSize(15f);
        et.setTextColor(Themes.color(ctx, R.attr.nexText));
        et.setHintTextColor(Themes.color(ctx, R.attr.nexText2));
    }

    /** Standard dialog content padding: 24dp sides (dp-scaled, never
     *  raw px), 8dp above the first field, none below — the dialog's
     *  own button bar provides the bottom spacing. */
    static void padDialog(LinearLayout layout) {
        Context ctx = layout.getContext();
        layout.setPadding(dp(ctx, 24), dp(ctx, 8), dp(ctx, 24), 0);
    }

    /** Full-width child with a dp top margin, for spacing stacked
     *  boxed fields / hints inside a dialog layout. */
    static void topMargin(View v, int marginDp) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(v.getContext(), marginDp);
        v.setLayoutParams(lp);
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
