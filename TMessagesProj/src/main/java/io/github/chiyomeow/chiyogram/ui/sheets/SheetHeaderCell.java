package io.github.chiyomeow.chiyogram.ui.sheets;

import android.content.Context;
import android.os.Build;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.Nullable;
import androidx.core.view.ViewCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.LocaleController;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;

/**
 * Header view for {@link BottomSheetBuilder} sheets supporting optional large-title typography
 * and a link-clickable subtitle line.
 */
public class SheetHeaderCell extends LinearLayout {

    private static final int DEFAULT_HEIGHT_DP = 40;

    private final TextView textView;
    private final TextView textView2;

    public SheetHeaderCell(Context context) {
        this(context, Theme.key_dialogTextBlue2, 23, 15, 0, false, null);
    }

    public SheetHeaderCell(
            Context context,
            int textColorKey,
            int horizontalPaddingDp,
            int topPaddingDp,
            int bottomMarginDp,
            boolean showSubtitle,
            @Nullable Theme.ResourcesProvider resourcesProvider
    ) {
        super(context);
        setOrientation(LinearLayout.VERTICAL);
        setPadding(
                AndroidUtilities.dp(horizontalPaddingDp),
                AndroidUtilities.dp(topPaddingDp),
                AndroidUtilities.dp(horizontalPaddingDp),
                0
        );

        textView = new TextView(context);
        textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        textView.setTypeface(AndroidUtilities.bold());
        textView.setEllipsize(TextUtils.TruncateAt.END);
        textView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        textView.setMinHeight(AndroidUtilities.dp(DEFAULT_HEIGHT_DP - topPaddingDp));
        textView.setTextColor(Theme.getColor(textColorKey, resourcesProvider));
        textView.setTag(textColorKey);
        addView(textView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        textView2 = new TextView(context);
        textView2.setTextSize(13);
        textView2.setMovementMethod(new AndroidUtilities.LinkMovementMethodMy());
        textView2.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, resourcesProvider));
        addView(textView2, LayoutHelper.createLinear(
                LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 0, 4, 0, bottomMarginDp));
        if (!showSubtitle) {
            textView2.setVisibility(View.GONE);
        }

        ViewCompat.setAccessibilityHeading(this, true);
    }

    public SheetHeaderCell setBigTitle(boolean enabled) {
        if (enabled) {
            textView.setTypeface(AndroidUtilities.getTypeface("fonts/mw_bold.ttf"));
        } else {
            textView.setTypeface(AndroidUtilities.getTypeface("fonts/rmedium.ttf"));
        }
        return this;
    }

    @Override
    public void setLayoutParams(ViewGroup.LayoutParams params) {
        if (params != null) {
            params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        }
        super.setLayoutParams(params);
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        super.onMeasure(
                MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        );
    }

    public void setText(CharSequence text) {
        textView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
        textView.setText(text);
    }

    public void setText2(CharSequence text) {
        if (textView2.getVisibility() != View.VISIBLE) {
            textView2.setVisibility(View.VISIBLE);
        }
        textView2.setText(text);
    }

    public TextView getTextView() {
        return textView;
    }

    public TextView getTextView2() {
        return textView2;
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            info.setHeading(true);
        } else {
            AccessibilityNodeInfo.CollectionItemInfo collection = info.getCollectionItemInfo();
            if (collection != null) {
                info.setCollectionItemInfo(AccessibilityNodeInfo.CollectionItemInfo.obtain(
                        collection.getRowIndex(),
                        collection.getRowSpan(),
                        collection.getColumnIndex(),
                        collection.getColumnSpan(),
                        true
                ));
            }
        }
        info.setEnabled(true);
    }
}
