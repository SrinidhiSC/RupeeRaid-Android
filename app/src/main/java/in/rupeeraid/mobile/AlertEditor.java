package in.rupeeraid.mobile;

import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.*;
import androidx.core.graphics.ColorUtils;
import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.json.JSONArray;
import org.json.JSONObject;
import static in.rupeeraid.mobile.MarketWidgets.*;

final class AlertEditor {
    static void open(MainActivity a, JSONObject game) {
        showDialog(a, game, false);
    }

    static void openUniversal(MainActivity a) {
        showDialog(a, null, true);
    }

    private static void showDialog(MainActivity a, JSONObject game, boolean universal) {
        if (a.isFinishing() || a.isDestroyed()) return;
        if (!universal && game == null) return;
        MarketWidgets w = new MarketWidgets(a);
        String gameId = universal ? "" : Market.text(game, "id");
        JSONObject active = universal ? a.alertState.optJSONObject("universal") : a.gameRule(gameId);
        String defaultMode = PriceAlerts.LOW;
        String[] selectedMode = {active == null ? defaultMode : active.optString("mode", defaultMode)};
        if (universal && PriceAlerts.TARGET.equals(selectedMode[0])) selectedMode[0] = PriceAlerts.LOW;

        Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout card = w.column();
        card.setBackground(w.bordered(PANEL, LINE, 1, 20));
        w.pad(card, 18, 16, 18, 16);

        // Header row: title + subtitle + close X
        LinearLayout header = w.row();
        header.setGravity(Gravity.TOP);
        LinearLayout titleCol = w.column();
        TextView title = w.text(universal ? "Wishlist-wide alerts" : "Price alert", 19, WHITE, true);
        titleCol.addView(title);
        TextView subtitle = w.text(universal ? "All wishlist games" : Market.text(game, "title"), 13, LILAC, false);
        subtitle.setPadding(0, w.dp(3), 0, 0);
        w.ellipsis(subtitle, 1);
        titleCol.addView(subtitle);
        header.addView(titleCol, w.flex());

        FrameLayout close = w.iconButton("close", "Close", dialog::dismiss);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(w.dp(36), w.dp(36));
        closeLp.setMarginStart(w.dp(8));
        header.addView(close, closeLp);
        card.addView(header);

        ScrollView scroll = new ScrollView(a);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout form = w.column();
        form.setPadding(0, w.dp(14), 0, w.dp(4));
        scroll.addView(form);

        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1);
        card.addView(scroll, scrollLp);

        // Notify me when section
        form.addView(sectionHeading(w, "NOTIFY ME WHEN", 0));

        String[][] choices = universal
                ? new String[][]{
                        {PriceAlerts.LOW, "All-time historical low"},
                        {PriceAlerts.YEAR_LOW, "One-year low or better"},
                        {PriceAlerts.QUARTER_LOW, "Three-month low or better"},
                        {PriceAlerts.STORE_LOW, "A selected store’s own historical low"},
                        {PriceAlerts.DROP, "Any price drop"}
                }
                : new String[][]{
                        {PriceAlerts.LOW, "All-time historical low"},
                        {PriceAlerts.YEAR_LOW, "One-year low or better"},
                        {PriceAlerts.QUARTER_LOW, "Three-month low or better"},
                        {PriceAlerts.STORE_LOW, "A selected store’s own historical low"},
                        {PriceAlerts.DROP, "Any price drop"},
                        {PriceAlerts.TARGET, "At or below a target price"}
                };

        EditText target = new EditText(a);
        target.setSingleLine(true);
        target.setTextColor(WHITE);
        target.setHintTextColor(MUTED);
        target.setTextSize(14);
        target.setHint("Target in " + PricingRegion.current.currency);
        target.setContentDescription("Target price in " + PricingRegion.current.currency);
        target.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        target.setBackground(w.bordered(BG, LINE, 1, 12));
        w.pad(target, 14, 12, 14, 12);
        if (!universal && active != null && active.optLong("target", -1) >= 0) {
            target.setText(BigDecimal.valueOf(active.optLong("target"), 2).stripTrailingZeros().toPlainString());
        }

        Map<String, View[]> modeViews = new LinkedHashMap<>();
        Runnable refreshModes = () -> {
            for (Map.Entry<String, View[]> entry : modeViews.entrySet()) {
                boolean picked = entry.getKey().equals(selectedMode[0]);
                LinearLayout row = (LinearLayout) entry.getValue()[0];
                TextView label = (TextView) entry.getValue()[1];
                View check = entry.getValue()[2];
                label.setTextColor(picked ? WHITE : 0xffcbd5e1);
                row.setSelected(picked);
                check.setVisibility(picked ? View.VISIBLE : View.INVISIBLE);
            }
            if (!universal) {
                target.setVisibility(PriceAlerts.TARGET.equals(selectedMode[0]) ? View.VISIBLE : View.GONE);
            }
        };

        int selectedTint = ColorUtils.blendARGB(PANEL, ACCENT, .16f);
        int unselectedModeStroke = ColorUtils.setAlphaComponent(LINE, 180);
        for (String[] choice : choices) {
            LinearLayout opt = w.row();
            opt.setMinimumHeight(w.dp(46));
            w.pad(opt, 14, 11, 12, 11);
            TextView label = w.text(choice[1], 14, WHITE, true);
            opt.addView(label, w.flex());
            MarketWidgets.Icon check = new MarketWidgets.Icon(a, "check", LILAC);
            LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(w.dp(17), w.dp(17));
            checkLp.setMarginStart(w.dp(8));
            opt.addView(check, checkLp);

            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = w.dp(7);
            form.addView(opt, lp);

            modeViews.put(choice[0], new View[]{opt, label, check});
            opt.setContentDescription(choice[1]);
            android.graphics.drawable.StateListDrawable bg = new android.graphics.drawable.StateListDrawable();
            bg.addState(new int[]{android.R.attr.state_selected}, w.bordered(selectedTint, ACCENT, 1.5f, 12));
            bg.addState(new int[]{}, w.bordered(RAISED, unselectedModeStroke, 1, 12));
            w.action(opt, bg, () -> {
                selectedMode[0] = choice[0];
                refreshModes.run();
            });
        }

        if (!universal) {
            LinearLayout.LayoutParams targetLp = new LinearLayout.LayoutParams(-1, -2);
            targetLp.topMargin = w.dp(8);
            form.addView(target, targetLp);
        }
        refreshModes.run();

        // Stores to monitor section (2-column grid of pills)
        form.addView(sectionHeading(w, "STORES TO MONITOR", 16));

        Map<Integer, Boolean> selectedShops = new LinkedHashMap<>();
        Map<Integer, View[]> shopViews = new LinkedHashMap<>();
        Runnable refreshShops = () -> {
            for (Map.Entry<Integer, View[]> entry : shopViews.entrySet()) {
                boolean picked = Boolean.TRUE.equals(selectedShops.get(entry.getKey()));
                LinearLayout pill = (LinearLayout) entry.getValue()[0];
                TextView label = (TextView) entry.getValue()[1];
                View check = entry.getValue()[2];
                label.setTextColor(picked ? LILAC : MUTED);
                pill.setSelected(picked);
                check.setVisibility(picked ? View.VISIBLE : View.GONE);
            }
        };

        LinearLayout gridRow = null;
        int colIndex = 0;
        for (int shop : Market.INR_SHOPS) {
            if (colIndex % 2 == 0) {
                gridRow = w.row();
                LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(-1, -2);
                rLp.topMargin = w.dp(7);
                form.addView(gridRow, rLp);
            }
            boolean initial = active == null || PriceAlerts.includes(active.optJSONArray("shops"), shop);
            selectedShops.put(shop, initial);

            LinearLayout pill = w.row();
            pill.setMinimumHeight(w.dp(42));
            w.pad(pill, 12, 9, 10, 9);
            TextView label = w.text(Market.shopName(shop), 12.5f, LILAC, true);
            w.ellipsis(label, 1);
            pill.addView(label, new LinearLayout.LayoutParams(-2, -2));
            MarketWidgets.Icon check = new MarketWidgets.Icon(a, "check", LILAC);
            LinearLayout.LayoutParams checkLp = new LinearLayout.LayoutParams(w.dp(13), w.dp(13));
            checkLp.setMarginStart(w.dp(5));
            pill.addView(check, checkLp);

            LinearLayout.LayoutParams pLp = new LinearLayout.LayoutParams(0, -2, 1);
            if (colIndex % 2 == 1) pLp.setMarginStart(w.dp(8));
            gridRow.addView(pill, pLp);

            shopViews.put(shop, new View[]{pill, label, check});
            final int shopId = shop;
            pill.setContentDescription(Market.shopName(shop));
            android.graphics.drawable.StateListDrawable pillBg = new android.graphics.drawable.StateListDrawable();
            pillBg.addState(new int[]{android.R.attr.state_selected}, w.bordered(selectedTint, ACCENT, 1, 10));
            pillBg.addState(new int[]{}, w.bordered(RAISED, LINE, 1, 10));
            w.action(pill, pillBg, () -> {
                selectedShops.put(shopId, !Boolean.TRUE.equals(selectedShops.get(shopId)));
                refreshShops.run();
            });
            colIndex++;
        }
        if (colIndex % 2 == 1 && gridRow != null) {
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 0, 1);
            sp.setMarginStart(w.dp(8));
            gridRow.addView(new View(a), sp);
        }
        refreshShops.run();

        boolean add = !universal && a.needsWaitlist(game);
        if (!universal) {
            TextView hint = w.text(
                    (add ? "Saving also adds this game to your ITAD Wishlist. " : "")
                            + "The first price from each store starts tracking. Android checks periodically while online.",
                    12, MUTED, false);
            hint.setPadding(0, w.dp(12), 0, 0);
            form.addView(hint);
        }

        TextView error = w.text("", 12.5f, 0xffff8fa3, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setPadding(0, w.dp(8), 0, 0);
        error.setVisibility(View.GONE);
        form.addView(error);

        // Footer actions
        LinearLayout footer = w.row();
        LinearLayout.LayoutParams footerLp = new LinearLayout.LayoutParams(-1, -2);
        footerLp.topMargin = w.dp(14);
        card.addView(footer, footerLp);

        if (active != null) {
            TextView turnOff = w.text("Turn off", 13.5f, 0xfffb7185, true);
            turnOff.setGravity(Gravity.CENTER);
            turnOff.setMinHeight(w.dp(42));
            w.pad(turnOff, 10, 8, 10, 8);
            w.action(turnOff, w.bordered(Color.TRANSPARENT, Color.TRANSPARENT, 0, 10), () -> {
                dialog.dismiss();
                if (universal) a.disableUniversalAlert();
                else a.disableAlert(gameId);
            });
            footer.addView(turnOff);
        }

        footer.addView(new View(a), new LinearLayout.LayoutParams(0, 0, 1));

        TextView cancel = w.text("Cancel", 14, MUTED, true);
        cancel.setGravity(Gravity.CENTER);
        cancel.setMinHeight(w.dp(42));
        w.pad(cancel, 14, 8, 14, 8);
        w.action(cancel, w.bordered(Color.TRANSPARENT, Color.TRANSPARENT, 0, 12), dialog::dismiss);
        footer.addView(cancel);

        String saveLabel = universal ? "Apply" : (add ? "Add & save" : "Save alert");
        TextView apply = w.text(saveLabel, 14, INK, true);
        apply.setGravity(Gravity.CENTER);
        apply.setMinHeight(w.dp(42));
        w.pad(apply, 22, 10, 22, 10);
        GradientDrawable applyBg = new GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT, new int[]{ACCENT, SECONDARY});
        applyBg.setCornerRadius(w.dp(12));
        LinearLayout.LayoutParams applyLp = new LinearLayout.LayoutParams(-2, -2);
        applyLp.setMarginStart(w.dp(6));
        w.action(apply, applyBg, () -> {
            JSONArray ids = new JSONArray();
            for (Map.Entry<Integer, Boolean> item : selectedShops.entrySet()) {
                if (Boolean.TRUE.equals(item.getValue())) ids.put(item.getKey().intValue());
            }
            if (ids.length() == 0) {
                error.setText("Select at least one store.");
                error.setVisibility(View.VISIBLE);
                return;
            }
            long price = -1;
            if (!universal && PriceAlerts.TARGET.equals(selectedMode[0])) {
                try {
                    price = new BigDecimal(target.getText().toString().trim()).movePointRight(2).longValueExact();
                    if (price < 0) throw new NumberFormatException();
                } catch (Exception ex) {
                    error.setText("Enter a valid target price (up to two decimals).");
                    error.setVisibility(View.VISIBLE);
                    return;
                }
            }
            if (a.busy) {
                error.setText("Wait for the current change to finish.");
                error.setVisibility(View.VISIBLE);
                return;
            }
            dialog.dismiss();
            if (universal) a.saveUniversalAlert(selectedMode[0], ids);
            else a.saveAlert(game, selectedMode[0], ids, price);
        });
        footer.addView(apply, applyLp);

        dialog.setContentView(card);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            int screenW = a.getResources().getDisplayMetrics().widthPixels;
            int maxW = Math.min(screenW - w.dp(28), w.dp(460));
            window.setLayout(maxW, ViewGroup.LayoutParams.WRAP_CONTENT);
            WindowManager.LayoutParams lp = window.getAttributes();
            lp.dimAmount = 0.72f;
            window.setAttributes(lp);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        }
        MarketWidgets.showDialog(a, dialog);
    }

    private static TextView sectionHeading(MarketWidgets w, String label, int topDp) {
        TextView heading = w.text(label.toUpperCase(Locale.ROOT), 11, MUTED, true);
        heading.setLetterSpacing(.10f);
        heading.setPadding(w.dp(2), w.dp(topDp), 0, w.dp(2));
        return heading;
    }

    private AlertEditor() {}
}
