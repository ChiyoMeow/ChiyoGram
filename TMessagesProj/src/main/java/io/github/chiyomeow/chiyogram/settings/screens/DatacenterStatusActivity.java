package io.github.chiyomeow.chiyogram.settings.screens;

import static org.telegram.messenger.LocaleController.getString;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DocumentObject;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.LocaleController;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.SvgHelper;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.LinkSpanDrawable;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.URLSpanNoUnderline;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalRecyclerView;

import java.util.ArrayList;

import io.github.chiyomeow.chiyogram.features.appearance.theme.ThemeConfig;
import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterInfo;
import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterNames;
import io.github.chiyomeow.chiyogram.features.diagnostics.datacenter.DatacenterProbe;
import io.github.chiyomeow.chiyogram.settings.base.BaseChiyoSettingsActivity;
import io.github.chiyomeow.chiyogram.settings.components.SettingsItems;

/**
 * Modern {@code UniversalFragment}-based Telegram datacenter latency monitor screen.
 */
public class DatacenterStatusActivity extends BaseChiyoSettingsActivity
        implements NotificationCenter.NotificationCenterDelegate {

    private static final String DATACENTER_DOCS_URL = "https://core.telegram.org/api/datacenter";

    private static final int ID_HEADER = 1;
    private static final int ID_DC_BASE = 100;

    static {
        UItem.UItemFactory.setup(new DatacenterRowFactory());
    }

    private final int dcToHighlight;
    private DatacenterHeaderCell headerCell;

    public DatacenterStatusActivity() {
        this(0);
    }

    public DatacenterStatusActivity(int dcToHighlight) {
        this.dcToHighlight = dcToHighlight;
    }

    @Override
    protected CharSequence getTitle() {
        return getString(R.string.DatacenterStatus);
    }

    @Override
    public boolean onFragmentCreate() {
        NotificationCenter.getGlobalInstance().addObserver(this, NotificationCenter.proxyCheckDone);
        for (DatacenterInfo info : DatacenterProbe.getDatacenters()) {
            DatacenterProbe.probe(currentAccount, info, false, null);
        }
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        super.onFragmentDestroy();
        NotificationCenter.getGlobalInstance().removeObserver(this, NotificationCenter.proxyCheckDone);
    }

    @Override
    protected void onPrepareViews(Context context) {
        headerCell = new DatacenterHeaderCell(context, currentAccount, getResourceProvider());
    }

    @Override
    protected void onViewCreated(Context context) {
        if (dcToHighlight >= 1 && dcToHighlight <= DatacenterNames.DC_COUNT) {
            scrollToRow(rowKeyForDc(dcToHighlight), null);
        }
    }

    @Override
    protected void buildItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (headerCell != null) {
            items.add(SettingsItems.custom(ID_HEADER, headerCell));
            items.add(SettingsItems.shadow(null));
        }

        items.add(SettingsItems.header(getString(R.string.DatacenterStatus)));
        for (DatacenterInfo info : DatacenterProbe.getDatacenters()) {
            UItem dcItem = DatacenterRowFactory.of(ID_DC_BASE + info.id, info);
            addRow(items, dcItem, rowKeyForDc(info.id), null);
        }
        items.add(SettingsItems.shadow(null));
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        if (item == null) {
            return;
        }
        if (item.intValue >= 1 && item.intValue <= DatacenterNames.DC_COUNT) {
            DatacenterInfo info = DatacenterProbe.getDatacenter(item.intValue);
            DatacenterProbe.probe(currentAccount, info, true, () -> updateItems(false));
        }
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.proxyCheckDone) {
            updateItems(false);
        }
    }

    private static String rowKeyForDc(int dcId) {
        return "dc_" + dcId;
    }

    private static CharSequence buildDatacenterAboutText() {
        String text = getString(R.string.DatacenterStatusAbout);
        SpannableStringBuilder builder = new SpannableStringBuilder(text);
        int index1 = text.indexOf("**");
        int index2 = text.lastIndexOf("**");
        if (index1 >= 0 && index2 >= 0 && index1 != index2) {
            builder.replace(index2, index2 + 2, "");
            builder.replace(index1, index1 + 2, "");
            builder.setSpan(
                    new URLSpanNoUnderline(DATACENTER_DOCS_URL),
                    index1,
                    index2 - 2,
                    Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            );
        }
        return builder;
    }

    @SuppressLint("ViewConstructor")
    private static final class DatacenterHeaderCell extends FrameLayout
            implements NotificationCenter.NotificationCenterDelegate {

        private final int currentAccount;
        private final BackupImageView imageView;

        DatacenterHeaderCell(@NonNull Context context, int currentAccount, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.currentAccount = currentAccount;
            setBackgroundColor(Color.TRANSPARENT);

            imageView = new BackupImageView(context);
            addView(imageView, LayoutHelper.createFrame(120, 120, Gravity.CENTER_HORIZONTAL, 0, 16, 0, 0));

            imageView.setOnClickListener(view -> {
                if (imageView.getImageReceiver().getLottieAnimation() != null
                        && !imageView.getImageReceiver().getLottieAnimation().isRunning()) {
                    imageView.getImageReceiver().getLottieAnimation().setCurrentFrame(0, false);
                    imageView.getImageReceiver().getLottieAnimation().restart();
                }
            });
            imageView.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);

            TextView textView = new LinkSpanDrawable.LinksTextView(context, resourcesProvider);
            addView(textView, LayoutHelper.createFrame(
                    LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 36, 152, 36, 0));
            textView.setGravity(Gravity.CENTER_HORIZONTAL);
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            textView.setLinkTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkText, resourcesProvider));
            textView.setHighlightColor(Theme.getColor(Theme.key_windowBackgroundWhiteLinkSelection, resourcesProvider));
            textView.setMovementMethod(new AndroidUtilities.LinkMovementMethodMy());
            textView.setText(buildDatacenterAboutText());

            setSticker();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(196), MeasureSpec.EXACTLY)
            );
        }

        @Override
        protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            setSticker();
            NotificationCenter.getInstance(currentAccount).addObserver(this, NotificationCenter.diceStickersDidLoad);
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            NotificationCenter.getInstance(currentAccount).removeObserver(this, NotificationCenter.diceStickersDidLoad);
        }

        @Override
        public void didReceivedNotification(int id, int account, Object... args) {
            if (id == NotificationCenter.diceStickersDidLoad && args.length > 0) {
                String name = (String) args[0];
                if (AndroidUtilities.STICKERS_PLACEHOLDER_PACK_NAME.equals(name)) {
                    setSticker();
                }
            }
        }

        private void setSticker() {
            TLRPC.Document document = null;
            TLRPC.TL_messages_stickerSet set = MediaDataController.getInstance(currentAccount)
                    .getStickerSetByName(AndroidUtilities.STICKERS_PLACEHOLDER_PACK_NAME);
            if (set == null) {
                set = MediaDataController.getInstance(currentAccount)
                        .getStickerSetByEmojiOrName(AndroidUtilities.STICKERS_PLACEHOLDER_PACK_NAME);
            }
            if (set != null && set.documents.size() >= 3) {
                document = set.documents.get(2);
            }

            SvgHelper.SvgDrawable svgThumb = null;
            if (document != null) {
                svgThumb = DocumentObject.getSvgThumb(document.thumbs, Theme.key_emptyListPlaceholder, 0.2f);
            }
            if (svgThumb != null) {
                svgThumb.overrideWidthAndHeight(512, 512);
            }

            if (document != null) {
                ImageLocation imageLocation = ImageLocation.getForDocument(document);
                imageView.setImage(imageLocation, "130_130", "tgs", svgThumb, set);
                imageView.getImageReceiver().setAutoRepeat(2);
            } else {
                MediaDataController.getInstance(currentAccount)
                        .loadStickersByEmojiOrName(AndroidUtilities.STICKERS_PLACEHOLDER_PACK_NAME, false, set == null);
            }
        }
    }

    @SuppressLint("ViewConstructor")
    private static final class DatacenterCell extends FrameLayout {

        private final Theme.ResourcesProvider resourcesProvider;
        private final TextView textView;
        private final TextView valueTextView;
        private boolean needDivider;

        DatacenterCell(Context context, Theme.ResourcesProvider resourcesProvider) {
            super(context);
            this.resourcesProvider = resourcesProvider;
            setBackgroundColor(Color.TRANSPARENT);

            textView = new TextView(context);
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            textView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            textView.setLines(1);
            textView.setMaxLines(1);
            textView.setSingleLine(true);
            textView.setEllipsize(TextUtils.TruncateAt.END);
            textView.setGravity((LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.CENTER_VERTICAL);
            addView(textView, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                    (LocaleController.isRTL ? 56 : 21), 10, (LocaleController.isRTL ? 21 : 56), 0));

            valueTextView = new TextView(context);
            valueTextView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
            valueTextView.setGravity(LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT);
            valueTextView.setLines(1);
            valueTextView.setMaxLines(1);
            valueTextView.setSingleLine(true);
            valueTextView.setCompoundDrawablePadding(AndroidUtilities.dp(6));
            valueTextView.setEllipsize(TextUtils.TruncateAt.END);
            valueTextView.setPadding(0, 0, 0, 0);
            addView(valueTextView, LayoutHelper.createFrame(
                    LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT,
                    (LocaleController.isRTL ? Gravity.RIGHT : Gravity.LEFT) | Gravity.TOP,
                    (LocaleController.isRTL ? 56 : 21), 35, (LocaleController.isRTL ? 21 : 56), 0));
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            super.onMeasure(
                    MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(widthMeasureSpec), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(AndroidUtilities.dp(64) + (needDivider ? 1 : 0), MeasureSpec.EXACTLY)
            );
        }

        void bind(DatacenterInfo info, boolean divider) {
            textView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText, resourcesProvider));
            textView.setText(DatacenterNames.formatTitle(info.id));
            needDivider = divider;
            setWillNotDraw(!needDivider);

            int colorKey;
            switch (DatacenterProbe.classifyStatus(info)) {
                case CHECKING:
                    valueTextView.setText(getString(R.string.Checking));
                    colorKey = Theme.key_windowBackgroundWhiteGrayText2;
                    break;
                case SLOW:
                    valueTextView.setText(String.format(
                            "%s, %s", getString(R.string.SpeedSlow), LocaleController.formatString(R.string.Ping, info.ping)));
                    colorKey = Theme.key_windowBackgroundWhiteRedText4;
                    break;
                case AVAILABLE_WITH_PING:
                    valueTextView.setText(String.format(
                            "%s, %s", getString(R.string.Available), LocaleController.formatString(R.string.Ping, info.ping)));
                    colorKey = Theme.key_windowBackgroundWhiteGreenText;
                    break;
                case AVAILABLE:
                    valueTextView.setText(getString(R.string.Available));
                    colorKey = Theme.key_windowBackgroundWhiteGreenText;
                    break;
                case UNAVAILABLE:
                default:
                    valueTextView.setText(getString(R.string.Unavailable));
                    colorKey = Theme.key_windowBackgroundWhiteRedText4;
                    break;
            }
            valueTextView.setTag(colorKey);
            valueTextView.setTextColor(Theme.getColor(colorKey, resourcesProvider));
            invalidate();
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            if (needDivider && !ThemeConfig.isHideDividers()) {
                canvas.drawLine(
                        LocaleController.isRTL ? 0 : AndroidUtilities.dp(20),
                        getMeasuredHeight() - 1,
                        getMeasuredWidth() - (LocaleController.isRTL ? AndroidUtilities.dp(20) : 0),
                        getMeasuredHeight() - 1,
                        Theme.dividerPaint
                );
            }
        }
    }

    public static final class DatacenterRowFactory extends UItem.UItemFactory<DatacenterCell> {

        static UItem of(int id, DatacenterInfo info) {
            UItem item = UItem.ofFactory(DatacenterRowFactory.class);
            item.id = id;
            item.intValue = info.id;
            item.longValue = info.ping;
            item.checked = info.checking;
            item.accent = info.available;
            item.enabled = !info.checking;
            item.object = info;
            return item;
        }

        @Override
        public DatacenterCell createView(
                Context context,
                RecyclerListView listView,
                int currentAccount,
                int classGuid,
                Theme.ResourcesProvider resourcesProvider
        ) {
            return new DatacenterCell(context, resourcesProvider);
        }

        @Override
        public void bindView(
                View view,
                UItem item,
                boolean divider,
                UniversalAdapter adapter,
                UniversalRecyclerView listView
        ) {
            if (view instanceof DatacenterCell cell && item.object instanceof DatacenterInfo info) {
                cell.bind(info, divider);
            }
        }

        @Override
        public boolean isClickable() {
            return true;
        }

        @Override
        public boolean equals(UItem a, UItem b) {
            return a.id == b.id && a.intValue == b.intValue;
        }

        @Override
        public boolean contentsEquals(UItem a, UItem b) {
            return a.id == b.id
                    && a.intValue == b.intValue
                    && a.longValue == b.longValue
                    && a.checked == b.checked
                    && a.accent == b.accent
                    && a.enabled == b.enabled;
        }
    }
}
