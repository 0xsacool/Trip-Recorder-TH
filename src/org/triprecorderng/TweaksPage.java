package org.triprecorderng;

import android.content.Context;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** The Tweaks screen: cards with switches and buttons, a Connection card and a Details sheet. */
final class TweaksPage {
    interface Host {
        void openSetting();

        void confirmModemReboot();

        /** Sets the code that is run about once a second while the page is shown. */
        void refresher(Runnable r);

        /** Registers an optional Back handler that returns true when it consumes the press. */
        void backHandler(BackHandler h);

        interface BackHandler {
            boolean onBack();
        }
    }

    private final Context c;
    private final Host host;
    private final Kit k;

    // what refresh() keeps up to date
    private TextView telemetryState;
    private Kit.SwitchView telemetrySwitch;
    private Kit.Row telemetryAllowRow;
    private Kit.Row telemetryUsageRow;
    private TextView[] telemetryModeChips;
    private TextView telemetryModeDesc;
    private Kit.Row telemetryMetricsRow;
    private Kit.Row telemetryColorRow;
    private Kit.Row telemetryStyleRow;
    private Kit.Row telemetryAutoHideRow;
    private Kit.SwitchView telemetryAutoHideSwitch;
    private TextView hotspotState;
    private Kit.SwitchView hotspotSwitch;
    private Kit.Row hotspotAllowRow;
    private Kit.Row hotspotSysRow;
    private LinearLayout hotspotLiveBox;
    private TextView hotspotIpValue;
    private TextView hotspotClientsValue;
    private TextView hotspotDataValue;
    private TextView hotspotRateValue;
    private TextView hotspotBreakValue;
    private Kit.Row hotspotCapRow;
    private LinearLayout hotspotCapBarWrap;
    private View hotspotCapBarFill;
    private Kit.SwitchView hotspotAutoSwitch;
    private Kit.SwitchView hotspotKeepSwitch;
    private Kit.SwitchView hotspotRelaySwitch;
    private Kit.Row hotspotRelayRow;
    private Kit.SwitchView hotspotFloatSwitch;
    private TextView hotspotInfoDesc;
    private TextView hotspotEditBtn;
    private TextView roamState;
    private Kit.SwitchView roamSwitch;
    private Kit.SwitchView keepRoamSwitch;
    private ActionView cloud;
    private ActionView avas;
    private Kit.SwitchView keepAvasSwitch;
    private ActionView modem;
    private Kit.SwitchView autoModemSwitch;
    private Kit.SwitchView blindSwitch;
    private LinearLayout blindCard;
    private LinearLayout blindOptions;
    private int blindOptionsShown = -1; // -1 not drawn yet, 0 folded, 1 unfolded
    private TextView blindState;
    private LinearLayout blindViews;
    private Kit.SwitchView blindParkSwitch;
    private Kit.SwitchView blindClusterSwitch;
    private Kit.Row blindClusterRow;
    private Kit.Row blindAllowRow;
    private Kit.SwitchView blindSpeedSwitch;
    private LinearLayout blindSpeedBox;
    private TextView blindSpeedValue;
    private Kit.SpeedSlider blindSpeedSlider;
    private int shownView = -1;
    private View dotCell;
    private TextView connCell;
    private TextView connCellNote;
    private TextView connBadge;
    private TextView connApps;
    private View dotNet;
    private TextView connNet;
    private View dotApn;
    private TextView connApn2;
    private TextView connApn3;
    private TextView connRaw;
    private FrameLayout sheet;

    static View build(Context c, Host host) {
        return new TweaksPage(c, host).create();
    }

    private TweaksPage(Context c, Host host) {
        this.c = c;
        this.host = host;
        this.k = new Kit(c);
    }

    // ---- the page --------------------------------------------------------------------------------
    private View create() {
        FrameLayout root = new FrameLayout(c);

        LinearLayout page = k.column();
        root.addView(page, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout head = k.row();
        TextView title = k.label(L.t("Tweaks"), 22, Kit.TEXT, Kit.BOLD);
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 26);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(detailsButton());
        page.addView(head, new LinearLayout.LayoutParams(-1, k.d(48)));

        // the cards scroll; the Connection card beside them stays where it is
        LinearLayout cols = new LinearLayout(c);
        cols.setOrientation(LinearLayout.HORIZONTAL);
        ScrollView sv = new ScrollView(c);
        sv.setVerticalScrollBarEnabled(false);
        LinearLayout left = k.column();
        left.addView(telemetryFloatCard());
        left.addView(hotspotCard(), k.gap(-1, -2, 0, 8));
        left.addView(chargingDiagnosticsCard(), k.gap(-1, -2, 0, 8));
        left.addView(roamingCard(), k.gap(-1, -2, 0, 8));
        left.addView(cloudCard(), k.gap(-1, -2, 0, 8));
        left.addView(avasCard(), k.gap(-1, -2, 0, 8));
        left.addView(modemCard(), k.gap(-1, -2, 0, 8));
        left.addView(blindSpotCard(), k.gap(-1, -2, 0, 8));
        left.addView(noteLine(), k.gap(-1, k.d(30), 0, 6));
        sv.addView(left, new ViewGroup.LayoutParams(-1, -2));
        cols.addView(sv, new LinearLayout.LayoutParams(0, -1, 400f));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, -2, 214f);
        rlp.setMarginStart(k.d(10));
        cols.addView(connectionCard(), rlp);
        page.addView(cols, new LinearLayout.LayoutParams(-1, 0, 1f));

        sheet = detailsSheet();
        root.addView(sheet, new FrameLayout.LayoutParams(-1, -1));

        host.refresher(new Runnable() {
            @Override public void run() {
                Hotspot.notePageVisible(c);
                refresh();
            }
        });
        host.backHandler(new Host.BackHandler() {
            @Override public boolean onBack() {
                if (sheet != null && sheet.getVisibility() == View.VISIBLE) {
                    sheet.setVisibility(View.GONE);
                    return true;
                }
                return false;
            }
        });
        Hotspot.notePageVisible(c);
        refresh();
        return root;
    }

    private View detailsButton() {
        LinearLayout b = k.row();
        b.setGravity(Gravity.CENTER);
        b.setPadding(k.d(18), 0, k.d(18), 0);
        b.setBackground(Ui.stroke(0x14FFFFFF, Kit.SHEET, 22 * k.scale, c));
        b.addView(new Kit.IconView(c, Kit.IconView.CODE_ICON, Kit.SOFT),
                new LinearLayout.LayoutParams(k.d(18), k.d(18)));
        TextView t = k.label(L.t("Details"), 14, Kit.SOFT, Kit.MEDIUM);
        t.setPadding(k.d(8), 0, 0, 0);
        b.addView(t);
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                sheet.setVisibility(View.VISIBLE);
            }
        });
        b.setLayoutParams(new LinearLayout.LayoutParams(-2, k.d(44)));
        return b;
    }

    private View chargingDiagnosticsCard() {
        LinearLayout card=k.card();
        Kit.Row row=k.buttonRow(L.t("Charging diagnostics"),L.t("Details are in the log file."),L.t("Details"),false);
        row.onClick(v->showChargingDiagnostics());
        card.addView(row.view,new LinearLayout.LayoutParams(-1,-2));
        return card;
    }

    private void showChargingDiagnostics() {
        String sample=ChargeRecorder.diagnostics;
        if(sample.isEmpty()||System.currentTimeMillis()-ChargeRecorder.diagnosticsWall>15_000)sample="--";
        Ui.show(new android.app.AlertDialog.Builder(c)
                .setTitle(L.t("Charging diagnostics"))
                .setMessage(L.ltr(sample))
                .setNeutralButton(L.t("Export log"),(d,w)->{
                    try {
                        java.io.File file=Diag.exportCharging(c);
                        android.widget.Toast.makeText(c,L.f("Saved %s",L.ltr(file.getPath())),android.widget.Toast.LENGTH_LONG).show();
                    } catch(Exception e) {
                        android.widget.Toast.makeText(c,L.f("Export failed: %s",e.getMessage()),android.widget.Toast.LENGTH_LONG).show();
                    }
                })
                .setPositiveButton(L.t("OK"),null));
    }

    private View noteLine() {
        LinearLayout l = k.row();
        l.addView(new Kit.IconView(c, Kit.IconView.INFO, Kit.MUTED), new LinearLayout.LayoutParams(k.d(16), k.d(16)));
        TextView a = k.label(L.t("Changes need the Vehicle data link turned on in"), 12.5f, Kit.MUTED, Kit.MEDIUM);
        a.setPadding(k.d(8), 0, k.d(6), 0);
        l.addView(a);
        TextView s = k.label(L.t("Setting"), 12.5f, Kit.ACCENT, Kit.BOLD);
        s.setPaintFlags(s.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        s.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.openSetting();
            }
        });
        l.addView(s);
        l.setPadding(k.d(4), 0, 0, 0);
        return l;
    }

    // ---- cards ---------------------------------------------------------------------------------------
    private View telemetryFloatCard() {
        LinearLayout card = k.card();

        LinearLayout big = k.row();
        big.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));
        LinearLayout text = k.column();
        text.addView(k.label(L.t("Floating telemetry"), 17, Kit.TEXT, Kit.BOLD));
        TextView desc = k.label(L.t("Show live battery temperature, power and consumption over other apps."),
                12.5f, Kit.MUTED, Kit.MEDIUM);
        desc.setPadding(0, k.d(3), 0, 0);
        text.addView(desc);
        telemetryState = k.label("", 13, Kit.MUTED, Kit.BOLD);
        telemetryState.setPadding(0, k.d(3), 0, 0);
        text.addView(telemetryState);
        big.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        telemetrySwitch = new Kit.SwitchView(c);
        big.addView(telemetrySwitch, new LinearLayout.LayoutParams(k.d(60), k.d(34)));
        big.setMinimumHeight(k.d(60));
        big.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.telemetryFloating(c);
                Prefs.setTelemetryFloating(c, on);
                Hotspot.onTelemetryToggleChanged(c, on);
                TelemetryOverlay.sync(c);
                refresh();
            }
        });
        card.addView(big, new LinearLayout.LayoutParams(-1, -2));

        telemetryAllowRow = k.buttonRow(L.t("Needs overlay permission"),
                L.t("Allow drawing over other apps so the floating telemetry window can appear."),
                L.t("Allow"), true);
        telemetryAllowRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Prefs.linkEnabled(c)) {
                    TelemetryOverlay.allowPermissions(c);
                } else {
                    openOverlayPermissionSetting();
                }
                refresh();
            }
        });
        telemetryAllowRow.divider();
        card.addView(telemetryAllowRow.view, new LinearLayout.LayoutParams(-1, -2));

        telemetryUsageRow = k.buttonRow(L.t("Needs usage access"),
                L.t("Allow usage access so the window shows only on the Launcher and hides over other apps."),
                L.t("Allow"), true);
        telemetryUsageRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Prefs.linkEnabled(c) && TelemetryOverlay.USAGE_PERM_ACTION.state != Tweaks.Action.FAILED) {
                    TelemetryOverlay.allowUsagePermission(c);
                } else {
                    openUsageAccessSetting();
                }
                refresh();
            }
        });
        telemetryUsageRow.divider();
        card.addView(telemetryUsageRow.view, new LinearLayout.LayoutParams(-1, -2));

        // 3-way Display mode selector: Launcher only | All apps | Hide
        card.addView(k.line(16));
        LinearLayout modeBox = k.column();
        modeBox.setPadding(k.d(16), k.d(10), k.d(16), k.d(12));
        modeBox.addView(k.label(L.t("Display mode"), 15, Kit.TEXT, Kit.BOLD));
        telemetryModeDesc = k.label("", 12.5f, Kit.MUTED, Kit.MEDIUM);
        telemetryModeDesc.setPadding(0, k.d(2), 0, k.d(8));
        modeBox.addView(telemetryModeDesc);
        LinearLayout modeRow = k.row();
        String[] modeLabels = new String[]{L.t("Launcher only"), L.t("All apps"), L.t("Hide")};
        telemetryModeChips = new TextView[3];
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            TextView ch = k.label(modeLabels[i], 13, Kit.SOFT, Kit.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setEllipsize(android.text.TextUtils.TruncateAt.END);
            ch.setPadding(k.d(8), 0, k.d(8), 0);
            ch.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx == 2) {
                        Prefs.setTelemetryFloating(c, false);
                        Hotspot.onTelemetryToggleChanged(c, false);
                        TelemetryOverlay.sync(c);
                    } else {
                        int targetMode = idx == 0
                                ? TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY
                                : TelemetryOverlayModel.DISPLAY_ALL_APPS;
                        Prefs.setTelemetryDisplayMode(c, targetMode);
                        Prefs.setTelemetryFloating(c, true);
                        Hotspot.onTelemetryToggleChanged(c, true);
                        // Wake helper fg watcher first; never silently run appops GET_USAGE_STATS without explicit tap.
                        TelemetryOverlay.onDisplayModeChanged(c);
                    }
                    refresh();
                }
            });
            telemetryModeChips[i] = ch;
            LinearLayout.LayoutParams mlp = new LinearLayout.LayoutParams(0, k.d(36), 1f);
            if (i > 0) mlp.setMarginStart(k.d(8));
            modeRow.addView(ch, mlp);
        }
        modeBox.addView(modeRow, new LinearLayout.LayoutParams(-1, -2));
        card.addView(modeBox, new LinearLayout.LayoutParams(-1, -2));

        telemetryMetricsRow = k.buttonRow(L.t("Displayed metrics"), "", L.t("Customize"), false);
        telemetryMetricsRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showTelemetryMetricsDialog();
            }
        });
        telemetryMetricsRow.divider();
        card.addView(telemetryMetricsRow.view, new LinearLayout.LayoutParams(-1, -2));

        telemetryColorRow = k.buttonRow(L.t("Color theme"), "", L.t("Change"), false);
        telemetryColorRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showTelemetryColorDialog();
            }
        });
        telemetryColorRow.divider();
        card.addView(telemetryColorRow.view, new LinearLayout.LayoutParams(-1, -2));

        telemetryStyleRow = k.buttonRow(L.t("Layout, size & opacity"), "", L.t("Change"), false);
        telemetryStyleRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showTelemetryStyleDialog();
            }
        });
        telemetryStyleRow.divider();
        card.addView(telemetryStyleRow.view, new LinearLayout.LayoutParams(-1, -2));

        telemetryAutoHideSwitch = new Kit.SwitchView(c);
        telemetryAutoHideRow = k.switchRow(L.t("Hide inside EV TripLog"),
                L.t("Automatically hides while viewing EV TripLog and reappears over other apps."),
                telemetryAutoHideSwitch, true);
        telemetryAutoHideRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setTelemetryAutoHideInApp(c, !Prefs.telemetryAutoHideInApp(c));
                TelemetryOverlay.sync(c);
                refresh();
            }
        });
        telemetryAutoHideRow.divider();
        card.addView(telemetryAutoHideRow.view, new LinearLayout.LayoutParams(-1, -2));

        return card;
    }

    private void showTelemetryMetricsDialog() {
        final android.app.Dialog[] ref = new android.app.Dialog[1];
        android.util.DisplayMetrics dm = c.getResources().getDisplayMetrics();
        int statusBarRes = c.getResources().getIdentifier("status_bar_height", "dimen", "android");
        int statusBarH = statusBarRes > 0 ? c.getResources().getDimensionPixelSize(statusBarRes) : Ui.dp(c, 28);
        final int availDialogH = Math.max(Ui.dp(c, 260), dm.heightPixels - statusBarH - Ui.dp(c, 52));

        // Bound overall dialog panel height so the pinned Reset/Done footer can never clip on short screens or large fonts
        final LinearLayout panel = new LinearLayout(c) {
            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                int capped = hMode == MeasureSpec.UNSPECIFIED ? availDialogH : Math.min(hSize, availDialogH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(capped, MeasureSpec.AT_MOST));
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(Ui.stroke(Kit.LINE, Kit.SHEET, 20 * k.scale, c));
        panel.setPadding(k.d(20), k.d(14), k.d(20), k.d(14));

        LinearLayout head = k.row();
        head.addView(k.label(L.t("Displayed metrics"), 17, Kit.TEXT, Kit.BOLD));
        final TextView countBadge = k.label("", 12, Kit.ACCENT, Kit.BOLD);
        countBadge.setPadding(k.d(9), k.d(3), k.d(9), k.d(3));
        countBadge.setBackground(Ui.round(Kit.ACCENT_SOFT, 12 * k.scale, c));
        LinearLayout.LayoutParams cblp = new LinearLayout.LayoutParams(-2, -2);
        cblp.setMarginStart(k.d(10));
        head.addView(countBadge, cblp);
        head.addView(new View(c), new LinearLayout.LayoutParams(0, 1, 1f));

        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 18 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(15), k.d(15), Gravity.CENTER));
        close.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        head.addView(close, new LinearLayout.LayoutParams(k.d(34), k.d(34)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // Top interactive live capsule preview & 1..6 reorder strip (drag OR two-tap swap OR quick arrows)
        LinearLayout orderCard = k.column();
        orderCard.setBackground(Ui.stroke(Kit.LINE, Kit.CODE, 14 * k.scale, c));
        orderCard.setPadding(k.d(10), k.d(7), k.d(10), k.d(8));
        orderCard.setClipChildren(false);
        orderCard.setClipToPadding(false);

        LinearLayout orderBar = k.row();
        orderBar.setMinimumHeight(k.d(26));
        final TextView orderHint = k.label(L.t("Drag or tap 2 items to reorder"), 11.5f, Kit.MUTED, Kit.MEDIUM);
        orderHint.setSingleLine(true);
        orderHint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        orderBar.addView(orderHint, new LinearLayout.LayoutParams(0, -2, 1f));

        final LinearLayout quickActions = k.row();
        quickActions.setVisibility(View.GONE);
        orderBar.addView(quickActions, new LinearLayout.LayoutParams(-2, -2));
        orderCard.addView(orderBar, new LinearLayout.LayoutParams(-1, -2));

        final LinearLayout orderStrip = k.row();
        orderStrip.setGravity(Gravity.CENTER_VERTICAL);
        orderCard.addView(orderStrip, k.gap(-1, -2, 0, 5));
        panel.addView(orderCard, k.gap(-1, -2, 0, 8));

        // Responsive column count derived from minimum usable card width so labels never squish on narrow screens
        int dialogW = Math.min(k.d(780), dm.widthPixels - Ui.dp(c, 36));
        int gridInnerW = Math.max(0, dialogW - k.d(40));
        final int cols = Math.max(1, Math.min(4, gridInnerW / Math.max(1, k.d(172))));
        final boolean compactOrderBar = availDialogH < k.d(300);

        // Weighted bounded ScrollView respects incoming parent constraints so footer is always 100% visible
        final int maxScrollH = Math.max(Ui.dp(c, 72), Math.min(k.d(206), availDialogH - k.d(compactOrderBar ? 170 : 210)));
        ScrollView scroll = new ScrollView(c) {
            @Override protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
                int hMode = MeasureSpec.getMode(heightMeasureSpec);
                int hSize = MeasureSpec.getSize(heightMeasureSpec);
                int cap = hMode == MeasureSpec.UNSPECIFIED ? maxScrollH : Math.min(hSize, maxScrollH);
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(Math.max(0, cap), MeasureSpec.AT_MOST));
            }
        };
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout grid = k.column();
        scroll.addView(grid, new ViewGroup.LayoutParams(-1, -2));
        panel.addView(scroll, k.gap(-1, -2, 1f, 8));

        final TelemetryOverlayModel.Metric[] all = TelemetryOverlayModel.Metric.values();
        final LinearLayout[] cardViews = new LinearLayout[all.length];
        final FrameLayout[] iconBoxes = new FrameLayout[all.length];
        final TelemetryIcons.MetricIconView[] iconViews = new TelemetryIcons.MetricIconView[all.length];
        final TextView[] nameViews = new TextView[all.length];
        final TextView[] sampleViews = new TextView[all.length];
        final TextView[] rankBadges = new TextView[all.length];
        final int[] pickedIdx = new int[]{-1};
        final Runnable[] renderRef = new Runnable[1];

        LinearLayout curRow = null;
        for (int i = 0; i < all.length; i++) {
            final TelemetryOverlayModel.Metric m = all[i];
            if (i % cols == 0) {
                curRow = k.row();
                grid.addView(curRow, k.gap(-1, -2, 0, i == 0 ? 0 : 6));
            }

            LinearLayout card = k.row();
            card.setGravity(Gravity.CENTER_VERTICAL);
            card.setPadding(k.d(8), k.d(6), k.d(8), k.d(6));
            card.setMinimumHeight(k.d(50));

            FrameLayout icBox = new FrameLayout(c);
            TelemetryIcons.MetricIconView ic = new TelemetryIcons.MetricIconView(c, m, Kit.SOFT);
            icBox.addView(ic, new FrameLayout.LayoutParams(k.d(18), k.d(18), Gravity.CENTER));
            card.addView(icBox, new LinearLayout.LayoutParams(k.d(30), k.d(30)));

            LinearLayout txt = k.column();
            TextView nm = k.label(TelemetryOverlay.metricLabel(m), 12, Kit.TEXT, Kit.BOLD);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            txt.addView(nm);

            TextView smp = k.label(TelemetryIcons.sampleValue(m), 11, Kit.MUTED, Kit.MEDIUM);
            smp.setFontFeatureSettings("tnum");
            smp.setSingleLine(true);
            smp.setEllipsize(android.text.TextUtils.TruncateAt.END);
            smp.setPadding(0, k.d(1), 0, 0);
            txt.addView(smp);

            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, -2, 1f);
            tlp.setMarginStart(k.d(8));
            tlp.setMarginEnd(k.d(4));
            card.addView(txt, tlp);

            TextView badge = k.label("+", 11, Kit.MUTED, Kit.BOLD);
            badge.setGravity(Gravity.CENTER);
            card.addView(badge, new LinearLayout.LayoutParams(k.d(22), k.d(22)));

            card.setOnClickListener(v -> {
                java.util.List<TelemetryOverlayModel.Metric> cur = Prefs.telemetryMetrics(c);
                boolean isSelected = cur.contains(m);
                if (isSelected && cur.size() <= 1) {
                    android.widget.Toast.makeText(c, L.t("Keep at least 1 metric"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                if (!isSelected && cur.size() >= TelemetryOverlayModel.MAX_PILL_METRICS) {
                    android.widget.Toast.makeText(c, L.t("Maximum 6 metrics on the capsule"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
                pickedIdx[0] = -1;
                Prefs.setTelemetryMetrics(c, TelemetryOverlayModel.toggleMetric(cur, m));
                TelemetryOverlay.sync(c);
                renderRef[0].run();
                refresh();
            });

            cardViews[i] = card;
            iconBoxes[i] = icBox;
            iconViews[i] = ic;
            nameViews[i] = nm;
            sampleViews[i] = smp;
            rankBadges[i] = badge;

            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % cols != 0) clp.setMarginStart(k.d(7));
            curRow.addView(card, clp);
        }
        if (curRow != null && all.length % cols != 0) {
            int rem = cols - (all.length % cols);
            for (int r = 0; r < rem; r++) {
                LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(0, 1, 1f);
                sp.setMarginStart(k.d(7));
                curRow.addView(new View(c), sp);
            }
        }

        renderRef[0] = () -> {
            final java.util.List<TelemetryOverlayModel.Metric> selected = Prefs.telemetryMetrics(c);
            if (pickedIdx[0] >= selected.size()) pickedIdx[0] = -1;
            countBadge.setText(L.f("%1$d / %2$d selected", selected.size(), TelemetryOverlayModel.MAX_PILL_METRICS));

            orderHint.setText(pickedIdx[0] >= 0
                    ? L.t("Tap another item to swap or use arrows")
                    : L.t("Drag or tap 2 items to reorder"));
            orderHint.setTextColor(pickedIdx[0] >= 0 ? Kit.ACCENT : Kit.MUTED);

            quickActions.removeAllViews();
            if (pickedIdx[0] >= 0 && pickedIdx[0] < selected.size()) {
                final int pIdx = pickedIdx[0];
                final TelemetryOverlayModel.Metric pm = selected.get(pIdx);
                quickActions.setVisibility(View.VISIBLE);

                TextView leftBtn = k.label("◀", 11.5f, pIdx > 0 ? Kit.TEXT : Kit.DOT_OFF, Kit.BOLD);
                leftBtn.setGravity(Gravity.CENTER);
                leftBtn.setBackground(Ui.round(Kit.NEUTRAL_BG, 8 * k.scale, c));
                leftBtn.setOnClickListener(v -> {
                    if (pIdx > 0) {
                        java.util.List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.moveMetricTo(
                                Prefs.telemetryMetrics(c), pIdx, pIdx - 1);
                        pickedIdx[0] = pIdx - 1;
                        Prefs.setTelemetryMetrics(c, next);
                        TelemetryOverlay.sync(c);
                        renderRef[0].run();
                        refresh();
                    }
                });
                quickActions.addView(leftBtn, new LinearLayout.LayoutParams(k.d(36), k.d(28)));

                TextView rightBtn = k.label("▶", 11.5f, pIdx < selected.size() - 1 ? Kit.TEXT : Kit.DOT_OFF, Kit.BOLD);
                rightBtn.setGravity(Gravity.CENTER);
                rightBtn.setBackground(Ui.round(Kit.NEUTRAL_BG, 8 * k.scale, c));
                rightBtn.setOnClickListener(v -> {
                    java.util.List<TelemetryOverlayModel.Metric> cur = Prefs.telemetryMetrics(c);
                    if (pIdx < cur.size() - 1) {
                        java.util.List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.moveMetricTo(
                                cur, pIdx, pIdx + 1);
                        pickedIdx[0] = pIdx + 1;
                        Prefs.setTelemetryMetrics(c, next);
                        TelemetryOverlay.sync(c);
                        renderRef[0].run();
                        refresh();
                    }
                });
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(k.d(36), k.d(28));
                rlp.setMarginStart(k.d(6));
                quickActions.addView(rightBtn, rlp);

                if (selected.size() > 1) {
                    boolean lightApp = Kit.CARD == 0xFFFFFFFF;
                    TextView remBtn = k.label(L.t("Remove"), 11.5f, lightApp ? 0xFFB33636 : 0xFFE08080, Kit.BOLD);
                    remBtn.setGravity(Gravity.CENTER);
                    remBtn.setPadding(k.d(10), 0, k.d(10), 0);
                    remBtn.setBackground(Ui.round(lightApp ? 0x1FB33636 : 0x28D16868, 8 * k.scale, c));
                    remBtn.setOnClickListener(v -> {
                        pickedIdx[0] = -1;
                        Prefs.setTelemetryMetrics(c, TelemetryOverlayModel.toggleMetric(Prefs.telemetryMetrics(c), pm));
                        TelemetryOverlay.sync(c);
                        renderRef[0].run();
                        refresh();
                    });
                    LinearLayout.LayoutParams xlp = new LinearLayout.LayoutParams(-2, k.d(28));
                    xlp.setMarginStart(k.d(6));
                    quickActions.addView(remBtn, xlp);
                }
            } else {
                quickActions.setVisibility(View.GONE);
            }

            TelemetryIcons.OrderStrip.Style ost = new TelemetryIcons.OrderStrip.Style(
                    Kit.CARD, Kit.LINE, Kit.ACCENT_SOFT, Kit.ACCENT,
                    Kit.TEXT, Kit.MUTED, k.scale * (compactOrderBar ? 0.80f : 0.88f), !compactOrderBar);
            TelemetryIcons.OrderStrip.populate(c, orderStrip, selected, pickedIdx[0], ost,
                    new TelemetryIcons.OrderStrip.Listener() {
                        @Override public void onMove(int fromIdx, int toIdx) {
                            pickedIdx[0] = -1;
                            Prefs.setTelemetryMetrics(c, TelemetryOverlayModel.moveMetricTo(
                                    Prefs.telemetryMetrics(c), fromIdx, toIdx));
                            TelemetryOverlay.sync(c);
                            renderRef[0].run();
                            refresh();
                        }

                        @Override public void onTapSlot(int idx) {
                            if (pickedIdx[0] < 0) {
                                pickedIdx[0] = idx;
                                renderRef[0].run();
                            } else if (pickedIdx[0] == idx) {
                                pickedIdx[0] = -1;
                                renderRef[0].run();
                            } else {
                                java.util.List<TelemetryOverlayModel.Metric> next = TelemetryOverlayModel.swapMetrics(
                                        Prefs.telemetryMetrics(c), pickedIdx[0], idx);
                                pickedIdx[0] = -1;
                                Prefs.setTelemetryMetrics(c, next);
                                TelemetryOverlay.sync(c);
                                renderRef[0].run();
                                refresh();
                            }
                        }
                    });

            for (int i = 0; i < all.length; i++) {
                int rankIdx = selected.indexOf(all[i]);
                boolean sel = rankIdx >= 0;
                cardViews[i].setBackground(sel
                        ? Ui.stroke(Kit.ACCENT, Kit.ACCENT_SOFT, 12 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 12 * k.scale, c));
                iconBoxes[i].setBackground(Ui.round(sel ? Kit.ACCENT_SOFT : Kit.CODE, 10 * k.scale, c));
                iconViews[i].setColor(sel ? Kit.ACCENT : Kit.SOFT);
                nameViews[i].setTextColor(sel ? Kit.TEXT : Kit.SOFT);
                sampleViews[i].setTextColor(sel ? Kit.ACCENT : Kit.MUTED);
                rankBadges[i].setText(sel ? String.valueOf(rankIdx + 1) : "+");
                rankBadges[i].setTextColor(sel ? Kit.ON_ACCENT : Kit.MUTED);
                rankBadges[i].setBackground(sel
                        ? Ui.round(Kit.ACCENT, 12 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.CODE, 12 * k.scale, c));
            }
        };
        renderRef[0].run();

        LinearLayout btns = k.row();
        btns.setGravity(Gravity.END);
        TextView resetBtn = k.pill(L.t("Reset"), false);
        resetBtn.setOnClickListener(v -> {
            pickedIdx[0] = -1;
            Prefs.setTelemetryMetrics(c, TelemetryOverlayModel.defaultMetrics());
            TelemetryOverlay.sync(c);
            renderRef[0].run();
            refresh();
        });
        btns.addView(resetBtn, new LinearLayout.LayoutParams(-2, k.d(38)));

        TextView doneBtn = k.pill(L.t("Done"), true);
        doneBtn.setPadding(k.d(22), 0, k.d(22), 0);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, k.d(38));
        olp.setMarginStart(k.d(10));
        doneBtn.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        btns.addView(doneBtn, olp);
        panel.addView(btns, k.gap(-1, -2, 0, 10));

        ref[0] = showKitDialog(panel, 780);
    }

    private void showTelemetryColorDialog() {
        final android.app.Dialog[] ref = new android.app.Dialog[1];
        final LinearLayout panel = kitDialogPanel();

        LinearLayout head = k.row();
        head.addView(k.label(L.t("Color theme"), 18, Kit.TEXT, Kit.BOLD),
                new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 20 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(16), k.d(16), Gravity.CENTER));
        close.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        head.addView(close, new LinearLayout.LayoutParams(k.d(38), k.d(38)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // Live preview capsule reflecting chosen palette + accent
        final LinearLayout previewWrap = new LinearLayout(c);
        previewWrap.setGravity(Gravity.CENTER);
        previewWrap.setPadding(k.d(12), k.d(14), k.d(12), k.d(14));
        previewWrap.setBackground(Ui.round(Kit.CODE, 14 * k.scale, c));
        final LinearLayout previewPill = k.row();
        previewPill.setPadding(k.d(14), k.d(9), k.d(16), k.d(9));
        final View previewDot = new View(c);
        LinearLayout.LayoutParams pdlp = new LinearLayout.LayoutParams(k.d(9), k.d(9));
        pdlp.setMarginEnd(k.d(10));
        previewPill.addView(previewDot, pdlp);
        final TextView previewLbl1 = k.label(L.t("BAT TEMP"), 10, Kit.MUTED, Kit.MEDIUM);
        final TextView previewVal1 = k.label("34°C", 15, Kit.TEXT, Kit.BOLD);
        LinearLayout pc1 = k.column();
        pc1.addView(previewLbl1);
        pc1.addView(previewVal1);
        previewPill.addView(pc1);
        final View previewDiv = new View(c);
        LinearLayout.LayoutParams pdivLp = new LinearLayout.LayoutParams(Math.max(1, Ui.dp(c, 1)), k.d(24));
        pdivLp.setMarginStart(k.d(12));
        pdivLp.setMarginEnd(k.d(12));
        previewPill.addView(previewDiv, pdivLp);
        final TextView previewLbl2 = k.label(L.t("POWER"), 10, Kit.MUTED, Kit.MEDIUM);
        final TextView previewVal2 = k.label("+16.4 kW", 15, Kit.TEXT, Kit.BOLD);
        LinearLayout pc2 = k.column();
        pc2.addView(previewLbl2);
        pc2.addView(previewVal2);
        previewPill.addView(pc2);
        previewWrap.addView(previewPill, new LinearLayout.LayoutParams(-2, -2));
        panel.addView(previewWrap, k.gap(-1, -2, 0, 12));

        // 2-column grid of all 6 surface themes
        panel.addView(k.label(L.t("Surface palette"), 12.5f, Kit.MUTED, Kit.BOLD), k.gap(-1, -2, 0, 12));
        final TelemetryOverlayModel.ColorPreset[] presets = TelemetryOverlayModel.ColorPreset.values();
        final LinearLayout[] presetCards = new LinearLayout[presets.length];
        final TextView[] presetChecks = new TextView[presets.length];

        final TelemetryOverlayModel.AccentPreset[] accents = TelemetryOverlayModel.AccentPreset.values();
        final FrameLayout[] accentRings = new FrameLayout[accents.length];
        final View[] accentDots = new View[accents.length];
        final TextView[] accentLabels = new TextView[accents.length];

        final Runnable paint = () -> {
            boolean day = TelemetryOverlay.isDayLightMode(c);
            TelemetryOverlayModel.ColorPreset curP = Prefs.telemetryPalette(c);
            TelemetryOverlayModel.AccentPreset curA = Prefs.telemetryAccent(c);
            TelemetryOverlay.Palette active = TelemetryOverlay.Palette.resolve(curP, curA, day);

            GradientDrawable pillBg = new GradientDrawable();
            pillBg.setColor(active.surface(Prefs.telemetryOpacity(c)));
            pillBg.setCornerRadius(k.d(18));
            pillBg.setStroke(Math.max(1, Ui.dp(c, 1)), active.hairline);
            previewPill.setBackground(pillBg);
            GradientDrawable dotG = new GradientDrawable();
            dotG.setShape(GradientDrawable.OVAL);
            dotG.setColor(active.accent);
            previewDot.setBackground(dotG);
            previewLbl1.setTextColor(active.textTertiary);
            previewVal1.setTextColor(active.textPrimary);
            previewDiv.setBackgroundColor(active.divider);
            previewLbl2.setTextColor(active.textTertiary);
            previewVal2.setTextColor(active.textPrimary);

            for (int i = 0; i < presets.length; i++) {
                boolean sel = presets[i] == curP;
                TelemetryOverlay.Palette sample = TelemetryOverlay.Palette.resolve(presets[i], curA, day);
                GradientDrawable bg = new GradientDrawable();
                bg.setColor(sample.surface(100));
                bg.setCornerRadius(k.d(12));
                bg.setStroke(sel ? Math.max(2, Ui.dp(c, 2)) : Math.max(1, Ui.dp(c, 1)),
                        sel ? Kit.ACCENT : sample.hairline);
                presetCards[i].setBackground(bg);
                presetChecks[i].setVisibility(sel ? View.VISIBLE : View.INVISIBLE);
            }

            for (int i = 0; i < accents.length; i++) {
                boolean sel = accents[i] == curA;
                GradientDrawable ring = new GradientDrawable();
                ring.setShape(GradientDrawable.OVAL);
                ring.setColor(0x00000000);
                if (sel) ring.setStroke(Math.max(2, Ui.dp(c, 2)), Kit.ACCENT);
                accentRings[i].setBackground(ring);
                GradientDrawable d = new GradientDrawable();
                d.setShape(GradientDrawable.OVAL);
                d.setColor(TelemetryOverlay.Palette.swatchColor(accents[i], active.light));
                accentDots[i].setBackground(d);
                accentLabels[i].setTextColor(sel ? Kit.TEXT : Kit.MUTED);
            }
        };

        LinearLayout gridRow = null;
        boolean dayNow = TelemetryOverlay.isDayLightMode(c);
        for (int i = 0; i < presets.length; i++) {
            final TelemetryOverlayModel.ColorPreset cp = presets[i];
            if (i % 2 == 0) {
                gridRow = k.row();
                panel.addView(gridRow, k.gap(-1, -2, 0, i == 0 ? 8 : 6));
            }
            TelemetryOverlay.Palette sample = TelemetryOverlay.Palette.resolve(cp, TelemetryOverlayModel.AccentPreset.AUTO, dayNow);
            LinearLayout card = k.row();
            card.setPadding(k.d(12), k.d(10), k.d(10), k.d(10));
            View swatch = new View(c);
            GradientDrawable sg = new GradientDrawable();
            sg.setShape(GradientDrawable.OVAL);
            sg.setColor(sample.accent);
            swatch.setBackground(sg);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(k.d(10), k.d(10));
            slp.setMarginEnd(k.d(8));
            card.addView(swatch, slp);
            TextView nm = k.label(TelemetryOverlay.paletteName(cp), 12.5f, sample.textPrimary, Kit.BOLD);
            nm.setSingleLine(true);
            nm.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(nm, new LinearLayout.LayoutParams(0, -2, 1f));
            TextView chk = k.label("✓", 13, Kit.ACCENT, Kit.BOLD);
            card.addView(chk);
            card.setOnClickListener(v -> {
                Prefs.setTelemetryPalette(c, cp);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            });
            presetCards[i] = card;
            presetChecks[i] = chk;
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i % 2 == 1) clp.setMarginStart(k.d(8));
            gridRow.addView(card, clp);
        }

        // Accent color swatches
        panel.addView(k.label(L.t("Accent color"), 12.5f, Kit.MUTED, Kit.BOLD), k.gap(-1, -2, 0, 12));
        LinearLayout accRow = k.row();
        for (int i = 0; i < accents.length; i++) {
            final TelemetryOverlayModel.AccentPreset ap = accents[i];
            LinearLayout col = k.column();
            col.setGravity(Gravity.CENTER_HORIZONTAL);
            FrameLayout ring = new FrameLayout(c);
            View dot = new View(c);
            ring.addView(dot, new FrameLayout.LayoutParams(k.d(22), k.d(22), Gravity.CENTER));
            if (ap == TelemetryOverlayModel.AccentPreset.AUTO) {
                TextView aTag = k.label("A", 11, 0xFFFFFFFF, Kit.BOLD);
                aTag.setGravity(Gravity.CENTER);
                ring.addView(aTag, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
            }
            col.addView(ring, new LinearLayout.LayoutParams(k.d(34), k.d(34)));
            TextView al = k.label(TelemetryOverlay.accentName(ap), 10.5f, Kit.MUTED, Kit.MEDIUM);
            al.setSingleLine(true);
            al.setGravity(Gravity.CENTER);
            al.setPadding(0, k.d(3), 0, 0);
            col.addView(al);
            col.setOnClickListener(v -> {
                Prefs.setTelemetryAccent(c, ap);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            });
            accentRings[i] = ring;
            accentDots[i] = dot;
            accentLabels[i] = al;
            accRow.addView(col, new LinearLayout.LayoutParams(0, -2, 1f));
        }
        panel.addView(accRow, k.gap(-1, -2, 0, 8));
        paint.run();

        LinearLayout btns = k.row();
        btns.setGravity(Gravity.END);
        TextView resetBtn = k.pill(L.t("Reset"), false);
        resetBtn.setOnClickListener(v -> {
            Prefs.setTelemetryPalette(c, TelemetryOverlayModel.ColorPreset.OEM_AUTO);
            Prefs.setTelemetryAccent(c, TelemetryOverlayModel.AccentPreset.AUTO);
            TelemetryOverlay.sync(c);
            paint.run();
            refresh();
        });
        btns.addView(resetBtn, new LinearLayout.LayoutParams(-2, k.d(40)));

        TextView doneBtn = k.pill(L.t("Done"), true);
        doneBtn.setPadding(k.d(22), 0, k.d(22), 0);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, k.d(40));
        olp.setMarginStart(k.d(10));
        doneBtn.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        btns.addView(doneBtn, olp);
        panel.addView(btns, k.gap(-1, -2, 0, 14));

        ref[0] = showKitDialog(panel, 460);
    }

    private void showTelemetryStyleDialog() {
        final android.app.Dialog[] ref = new android.app.Dialog[1];
        final LinearLayout panel = kitDialogPanel();

        LinearLayout head = k.row();
        head.addView(k.label(L.t("Layout, size & opacity"), 18, Kit.TEXT, Kit.BOLD),
                new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 20 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(16), k.d(16), Gravity.CENTER));
        close.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        head.addView(close, new LinearLayout.LayoutParams(k.d(38), k.d(38)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // 2-column landscape studio: Left = Live Map Preview Stage, Right = Visual Layout + Sliders + Fixed % Presets
        LinearLayout body = k.row();
        body.setGravity(Gravity.TOP);

        // ---- Left column: Live automotive map preview stage ----
        FrameLayout stage = new FrameLayout(c);
        stage.setBackground(Ui.round(0xFF101824, 14 * k.scale, c));
        stage.setClipToOutline(true);
        stage.setMinimumHeight(k.d(272));

        final TelemetryIcons.MapPreviewStageView mapStage = new TelemetryIcons.MapPreviewStageView(c);
        stage.addView(mapStage, new FrameLayout.LayoutParams(-1, -1));

        final TextView liveTag = k.label(L.t("Live preview"), 10.5f, Kit.SOFT, Kit.BOLD);
        liveTag.setPadding(k.d(9), k.d(4), k.d(9), k.d(4));
        FrameLayout.LayoutParams ltlp = new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.START);
        ltlp.setMargins(k.d(10), k.d(10), 0, 0);
        stage.addView(liveTag, ltlp);

        final FrameLayout capsuleHost = new FrameLayout(c);
        capsuleHost.setPadding(k.d(12), k.d(36), k.d(12), k.d(38));
        stage.addView(capsuleHost, new FrameLayout.LayoutParams(-1, -1));

        final TextView summaryPill = k.label("", 11, Kit.TEXT, Kit.BOLD);
        summaryPill.setSingleLine(true);
        summaryPill.setEllipsize(android.text.TextUtils.TruncateAt.END);
        summaryPill.setPadding(k.d(10), k.d(4), k.d(10), k.d(4));
        FrameLayout.LayoutParams splp = new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        splp.setMargins(k.d(10), 0, k.d(10), k.d(10));
        stage.addView(summaryPill, splp);

        body.addView(stage, new LinearLayout.LayoutParams(0, -1, 0.43f));

        // ---- Right column: Layout schematics + Size slider & % presets + Opacity slider & % presets ----
        LinearLayout controls = k.column();
        LinearLayout.LayoutParams ctrlLp = new LinearLayout.LayoutParams(0, -2, 0.57f);
        ctrlLp.setMarginStart(k.d(16));
        body.addView(controls, ctrlLp);

        controls.addView(k.label(L.t("Layout"), 12.5f, Kit.MUTED, Kit.BOLD));
        LinearLayout layRow = k.row();
        final String[] layLabels = new String[]{L.t("Horizontal (over map)"), L.t("Vertical (side dock)")};
        final LinearLayout[] layCards = new LinearLayout[2];
        final TelemetryIcons.LayoutSchematicView[] laySchems = new TelemetryIcons.LayoutSchematicView[2];
        final TextView[] layTextViews = new TextView[2];
        controls.addView(layRow, k.gap(-1, -2, 0, 8));

        final int[] sizePresets = TelemetryOverlayModel.SIZE_PRESETS;
        final TextView[] sizeChipViews = new TextView[sizePresets.length];
        final TextView sizeLabel = k.label("", 12.5f, Kit.MUTED, Kit.BOLD);

        final int[] opPresets = TelemetryOverlayModel.OPACITY_PRESETS;
        final TextView[] opChipViews = new TextView[opPresets.length];
        final TextView opLabel = k.label("", 12.5f, Kit.MUTED, Kit.BOLD);

        final int[] liveSizePct = new int[]{Prefs.telemetrySizePct(c)};
        final int[] liveOpPct = new int[]{Prefs.telemetryOpacity(c)};
        final java.util.List<TelemetryOverlayModel.Metric> previewMetrics = Prefs.telemetryMetrics(c);

        final TelemetryIcons.OemSliderView sizeSlider = new TelemetryIcons.OemSliderView(
                c, TelemetryOverlayModel.MIN_SIZE_PCT, TelemetryOverlayModel.MAX_SIZE_PCT, 5);
        sizeSlider.setTicks(sizePresets);
        sizeSlider.setColors(Kit.OFF_TRACK, Kit.ACCENT, Kit.TEXT, Kit.ACCENT, Kit.MUTED);
        sizeSlider.setValue(liveSizePct[0]);

        final TelemetryIcons.OemSliderView opSlider = new TelemetryIcons.OemSliderView(
                c, TelemetryOverlayModel.MIN_OPACITY, TelemetryOverlayModel.MAX_OPACITY, 1);
        opSlider.setTicks(opPresets);
        opSlider.setColors(Kit.OFF_TRACK, Kit.ACCENT, Kit.TEXT, Kit.ACCENT, Kit.MUTED);
        opSlider.setValue(liveOpPct[0]);

        final Runnable paint = () -> {
            int curLay = Prefs.telemetryLayout(c);
            boolean vert = curLay == TelemetryOverlayModel.LAYOUT_VERTICAL;
            int szPct = liveSizePct[0];
            int opPct = liveOpPct[0];

            // 1. Update live map preview stage & miniature capsule
            boolean day = TelemetryOverlay.isDayLightMode(c);
            TelemetryOverlay.Palette pal = TelemetryOverlay.Palette.resolve(
                    Prefs.telemetryPalette(c), Prefs.telemetryAccent(c), day);
            mapStage.setTheme(pal.light, pal.accent);
            liveTag.setTextColor(pal.light ? 0xFF334455 : 0xFFB8C6D6);
            liveTag.setBackground(Ui.round(pal.light ? 0xCCF4F6F9 : 0xAA0C131E, 10 * k.scale, c));
            summaryPill.setTextColor(pal.light ? 0xFF1A232E : 0xFFE8EEF5);
            summaryPill.setBackground(Ui.round(pal.light ? 0xDCF4F6F9 : 0xBA0C131E, 10 * k.scale, c));
            summaryPill.setText(TelemetryOverlay.layoutName(curLay) + " · " + szPct + "% · " + opPct + "%");

            capsuleHost.removeAllViews();
            float sc = 0.72f * TelemetryOverlayModel.scaleFactorFromPct(szPct);
            LinearLayout pill = new LinearLayout(c);
            pill.setOrientation(vert ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            pill.setGravity(Gravity.CENTER);
            int pH = Math.max(4, Math.round(k.d(vert ? 9 : 11) * sc));
            int pV = Math.max(4, Math.round(k.d(vert ? 9 : 7) * sc));
            pill.setPadding(pH, pV, pH, pV);
            GradientDrawable pBg = new GradientDrawable();
            pBg.setColor(pal.surface(opPct));
            pBg.setCornerRadius(k.d(vert ? 14 : 20) * sc);
            pBg.setStroke(Math.max(1, Ui.dp(c, 1)), pal.hairline);
            pill.setBackground(pBg);

            View dot = new View(c);
            GradientDrawable dg = new GradientDrawable();
            dg.setShape(GradientDrawable.OVAL);
            dg.setColor(pal.accent);
            dot.setBackground(dg);
            int dotSz = Math.max(5, Math.round(k.d(8) * sc));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dotSz, dotSz);
            if (vert) dlp.bottomMargin = Math.max(3, Math.round(k.d(5) * sc));
            else dlp.setMarginEnd(Math.max(4, Math.round(k.d(8) * sc)));
            pill.addView(dot, dlp);

            int maxItems = Math.min(previewMetrics.size(), vert ? 4 : 3);
            for (int i = 0; i < maxItems; i++) {
                TelemetryOverlayModel.Metric m = previewMetrics.get(i);
                if (i > 0) {
                    View div = new View(c);
                    div.setBackgroundColor(pal.divider);
                    if (vert) {
                        LinearLayout.LayoutParams dv = new LinearLayout.LayoutParams(
                                Math.max(16, Math.round(k.d(42) * sc)), Math.max(1, Ui.dp(c, 1)));
                        dv.topMargin = Math.max(2, Math.round(k.d(4) * sc));
                        dv.bottomMargin = dv.topMargin;
                        pill.addView(div, dv);
                    } else {
                        LinearLayout.LayoutParams dv = new LinearLayout.LayoutParams(
                                Math.max(1, Ui.dp(c, 1)), Math.max(12, Math.round(k.d(22) * sc)));
                        dv.setMarginStart(Math.max(4, Math.round(k.d(8) * sc)));
                        dv.setMarginEnd(dv.getMarginStart());
                        pill.addView(div, dv);
                    }
                }
                LinearLayout col = k.column();
                col.setGravity(vert ? Gravity.CENTER_HORIZONTAL : Gravity.START);
                TextView l = new TextView(c);
                l.setText(TelemetryOverlay.shortLabel(m));
                l.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Math.max(7.5f, 9.5f * k.scale * sc));
                l.setTextColor(pal.textTertiary);
                l.setIncludeFontPadding(false);
                l.setSingleLine(true);
                l.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(l);

                TextView v = new TextView(c);
                v.setText(TelemetryIcons.sampleValue(m));
                v.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, Math.max(10f, 13.5f * k.scale * sc));
                v.setTypeface(Typeface.DEFAULT_BOLD);
                v.setFontFeatureSettings("tnum");
                v.setTextColor(pal.textPrimary);
                v.setIncludeFontPadding(false);
                v.setSingleLine(true);
                v.setEllipsize(android.text.TextUtils.TruncateAt.END);
                col.addView(v);
                pill.addView(col);
            }
            capsuleHost.addView(pill, new FrameLayout.LayoutParams(
                    -2, -2, vert ? (Gravity.CENTER_VERTICAL | Gravity.END) : Gravity.CENTER));

            // 2. Update layout schematic cards
            for (int i = 0; i < layCards.length; i++) {
                boolean sel = i == curLay;
                layCards[i].setBackground(sel
                        ? Ui.stroke(Kit.ACCENT, Kit.ACCENT_SOFT, 12 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 12 * k.scale, c));
                layTextViews[i].setTextColor(sel ? Kit.ACCENT : Kit.SOFT);
                laySchems[i].setColors(
                        Kit.CODE,
                        sel ? Kit.ACCENT : Kit.LINE,
                        Kit.LINE,
                        sel ? Kit.ACCENT : Kit.OFF_THUMB,
                        sel ? Kit.ON_ACCENT : Kit.CARD);
            }

            // 3. Update size label & fixed % presets
            sizeLabel.setText(L.t("Window size") + " · " + szPct + "%");
            for (int i = 0; i < sizeChipViews.length; i++) {
                boolean sel = szPct == sizePresets[i];
                sizeChipViews[i].setTextColor(sel ? Kit.ON_ACCENT : Kit.SOFT);
                sizeChipViews[i].setBackground(sel
                        ? Ui.round(Kit.ACCENT, 16 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 16 * k.scale, c));
            }

            // 4. Update opacity label & fixed % presets
            opLabel.setText(L.t("Opacity") + " · " + opPct + "%");
            for (int i = 0; i < opChipViews.length; i++) {
                boolean sel = opPct == opPresets[i];
                opChipViews[i].setTextColor(sel ? Kit.ON_ACCENT : Kit.SOFT);
                opChipViews[i].setBackground(sel
                        ? Ui.round(Kit.ACCENT, 16 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 16 * k.scale, c));
            }
        };

        for (int i = 0; i < 2; i++) {
            final int mode = i;
            LinearLayout card = k.column();
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(k.d(10), k.d(9), k.d(10), k.d(9));
            TelemetryIcons.LayoutSchematicView sch = new TelemetryIcons.LayoutSchematicView(c, i == 1);
            card.addView(sch, new LinearLayout.LayoutParams(k.d(64), k.d(38)));
            TextView lbl = k.label(layLabels[i], 12.5f, Kit.SOFT, Kit.BOLD);
            lbl.setSingleLine(true);
            lbl.setEllipsize(android.text.TextUtils.TruncateAt.END);
            lbl.setGravity(Gravity.CENTER);
            lbl.setPadding(0, k.d(6), 0, 0);
            card.addView(lbl, new LinearLayout.LayoutParams(-1, -2));
            card.setOnClickListener(v -> {
                Prefs.setTelemetryLayout(c, mode);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            });
            layCards[i] = card;
            laySchems[i] = sch;
            layTextViews[i] = lbl;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            if (i > 0) lp.setMarginStart(k.d(8));
            layRow.addView(card, lp);
        }

        // Window size slider + fixed % preset chips
        controls.addView(sizeLabel, k.gap(-1, -2, 0, 12));
        sizeSlider.setListener(new TelemetryIcons.OemSliderView.Listener() {
            @Override public void onChanged(int value, boolean fromUser) {
                liveSizePct[0] = value;
                paint.run();
            }

            @Override public void onReleased(int value) {
                liveSizePct[0] = value;
                Prefs.setTelemetrySizePct(c, value);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            }
        });
        controls.addView(sizeSlider, k.gap(-1, k.d(34), 0, 4));

        LinearLayout sizeRow = k.row();
        for (int i = 0; i < sizePresets.length; i++) {
            final int pct = sizePresets[i];
            TextView ch = k.label(pct + "%", 12.5f, Kit.SOFT, Kit.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setOnClickListener(v -> {
                liveSizePct[0] = pct;
                sizeSlider.setValue(pct);
                Prefs.setTelemetrySizePct(c, pct);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            });
            sizeChipViews[i] = ch;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, k.d(34), 1f);
            if (i > 0) lp.setMarginStart(k.d(8));
            sizeRow.addView(ch, lp);
        }
        controls.addView(sizeRow, k.gap(-1, -2, 0, 4));

        // Opacity slider + fixed % preset chips
        controls.addView(opLabel, k.gap(-1, -2, 0, 12));
        opSlider.setListener(new TelemetryIcons.OemSliderView.Listener() {
            @Override public void onChanged(int value, boolean fromUser) {
                liveOpPct[0] = value;
                paint.run();
            }

            @Override public void onReleased(int value) {
                liveOpPct[0] = value;
                Prefs.setTelemetryOpacity(c, value);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            }
        });
        controls.addView(opSlider, k.gap(-1, k.d(34), 0, 4));

        LinearLayout opRow = k.row();
        for (int i = 0; i < opPresets.length; i++) {
            final int pct = opPresets[i];
            TextView ch = k.label(pct + "%", 12.5f, Kit.SOFT, Kit.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setOnClickListener(v -> {
                liveOpPct[0] = pct;
                opSlider.setValue(pct);
                Prefs.setTelemetryOpacity(c, pct);
                TelemetryOverlay.sync(c);
                paint.run();
                refresh();
            });
            opChipViews[i] = ch;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, k.d(34), 1f);
            if (i > 0) lp.setMarginStart(k.d(6));
            opRow.addView(ch, lp);
        }
        controls.addView(opRow, k.gap(-1, -2, 0, 4));

        panel.addView(body, k.gap(-1, -2, 0, 12));
        paint.run();

        LinearLayout btns = k.row();
        btns.setGravity(Gravity.END);
        TextView posBtn = k.pill(L.t("Reset position"), false);
        posBtn.setOnClickListener(v -> {
            TelemetryOverlay.resetPosition(c);
            android.widget.Toast.makeText(c, L.t("Window position reset"),
                    android.widget.Toast.LENGTH_SHORT).show();
        });
        btns.addView(posBtn, new LinearLayout.LayoutParams(-2, k.d(40)));

        TextView doneBtn = k.pill(L.t("Done"), true);
        doneBtn.setPadding(k.d(22), 0, k.d(22), 0);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, k.d(40));
        olp.setMarginStart(k.d(10));
        doneBtn.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        btns.addView(doneBtn, olp);
        panel.addView(btns, k.gap(-1, -2, 0, 14));

        ref[0] = showKitDialog(panel, 780);
    }

    private View hotspotCard() {
        LinearLayout card = k.card();

        LinearLayout big = k.row();
        big.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));
        LinearLayout text = k.column();
        text.addView(k.label(L.t("Wi-Fi Hotspot"), 17, Kit.TEXT, Kit.BOLD));
        TextView desc = k.label(L.t("Share the car's SIM internet as a Wi-Fi hotspot with a floating button."),
                12.5f, Kit.MUTED, Kit.MEDIUM);
        desc.setPadding(0, k.d(3), 0, 0);
        text.addView(desc);
        hotspotState = k.label("", 13, Kit.MUTED, Kit.BOLD);
        hotspotState.setPadding(0, k.d(3), 0, 0);
        text.addView(hotspotState);
        big.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        hotspotSwitch = new Kit.SwitchView(c);
        big.addView(hotspotSwitch, new LinearLayout.LayoutParams(k.d(60), k.d(34)));
        big.setMinimumHeight(k.d(60));
        big.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !shownHotspotOn();
                Hotspot.setEnabled(c, on);
                refresh();
            }
        });
        card.addView(big, new LinearLayout.LayoutParams(-1, -2));

        // Overlay & write-settings permission row (shown when overlay permission is missing)
        hotspotAllowRow = k.buttonRow(L.t("Needs overlay permission"),
                L.t("Allow drawing over other apps so the floating hotspot button can appear."),
                L.t("Allow"), true);
        hotspotAllowRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                if (Prefs.linkEnabled(c)) {
                    Hotspot.allowPermissions(c);
                } else {
                    openOverlayPermissionSetting();
                }
                refresh();
            }
        });
        hotspotAllowRow.divider();
        card.addView(hotspotAllowRow.view, new LinearLayout.LayoutParams(-1, -2));

        // Fallback to Android system hotspot/wireless settings when firmware refuses direct toggle
        hotspotSysRow = k.buttonRow(L.t("Open system hotspot settings"),
                L.t("If the car blocks automatic toggle, turn hotspot on or off in Android Settings."),
                L.t("Open"), true);
        hotspotSysRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                openSystemHotspotSettings();
            }
        });
        hotspotSysRow.divider();
        hotspotSysRow.setVisible(false);
        card.addView(hotspotSysRow.view, new LinearLayout.LayoutParams(-1, -2));

        // Live IP & shared data box (visible while hotspot is active)
        hotspotLiveBox = k.column();
        hotspotLiveBox.addView(k.line(16));
        LinearLayout metrics = k.column();
        metrics.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));

        LinearLayout ipRow = k.row();
        LinearLayout ipCol = k.column();
        ipCol.addView(k.label(L.t("IP address"), 12, Kit.MUTED, Kit.MEDIUM));
        hotspotIpValue = k.label("--", 15, Kit.TEXT, Kit.BOLD);
        hotspotIpValue.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        hotspotIpValue.setTextDirection(View.TEXT_DIRECTION_LTR);
        hotspotIpValue.setPadding(0, k.d(2), 0, 0);
        ipCol.addView(hotspotIpValue);
        ipRow.addView(ipCol, new LinearLayout.LayoutParams(0, -2, 1f));

        hotspotClientsValue = k.label("", 12, Kit.ACCENT, Kit.BOLD);
        hotspotClientsValue.setPadding(k.d(10), k.d(4), k.d(10), k.d(4));
        hotspotClientsValue.setBackground(Ui.round(Kit.ACCENT_SOFT, 10 * k.scale, c));
        ipRow.addView(hotspotClientsValue);
        metrics.addView(ipRow, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout dataRow = k.row();
        dataRow.setPadding(0, k.d(10), 0, 0);
        LinearLayout dataCol = k.column();
        LinearLayout dataHead = k.row();
        dataHead.addView(k.label(L.t("Shared data"), 12, Kit.MUTED, Kit.MEDIUM));
        hotspotRateValue = k.label("", 12, Kit.ACCENT, Kit.BOLD);
        hotspotRateValue.setPadding(k.d(8), 0, 0, 0);
        dataHead.addView(hotspotRateValue);
        dataCol.addView(dataHead);
        hotspotDataValue = k.label("0 B", 17, Kit.TEXT, Kit.BOLD);
        hotspotDataValue.setPadding(0, k.d(2), 0, 0);
        dataCol.addView(hotspotDataValue);
        hotspotBreakValue = k.label("", 12, Kit.MUTED, Kit.MEDIUM);
        hotspotBreakValue.setPadding(0, k.d(2), 0, 0);
        dataCol.addView(hotspotBreakValue);
        dataRow.addView(dataCol, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView resetBtn = k.pill(L.t("Reset"), false);
        resetBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Hotspot.resetUsage();
                refresh();
            }
        });
        dataRow.addView(resetBtn, new LinearLayout.LayoutParams(-2, k.d(36)));
        metrics.addView(dataRow, new LinearLayout.LayoutParams(-1, -2));

        hotspotLiveBox.addView(metrics, new LinearLayout.LayoutParams(-1, -2));
        card.addView(hotspotLiveBox, new LinearLayout.LayoutParams(-1, -2));

        // Data limit (MB) row with auto-cutoff
        hotspotCapRow = k.buttonRow(L.t("Data limit"),
                L.t("Leave empty for no limit. This is a total limit, not a speed limit."),
                L.t("Set"), false);
        hotspotCapRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showHotspotCapDialog();
            }
        });
        hotspotCapRow.divider();
        card.addView(hotspotCapRow.view, new LinearLayout.LayoutParams(-1, -2));

        // Slim usage bar under Data limit row (visible only when a cap is set)
        hotspotCapBarWrap = k.column();
        hotspotCapBarWrap.setPadding(k.d(30), 0, k.d(16), k.d(10));
        FrameLayout capTrack = new FrameLayout(c);
        capTrack.setBackground(Ui.round(Kit.OFF_TRACK, 3 * k.scale, c));
        hotspotCapBarFill = new View(c);
        hotspotCapBarFill.setBackground(Ui.round(Kit.ACCENT, 3 * k.scale, c));
        capTrack.addView(hotspotCapBarFill, new FrameLayout.LayoutParams(0, -1));
        hotspotCapBarWrap.addView(capTrack, new LinearLayout.LayoutParams(-1, k.d(5)));
        hotspotCapBarWrap.setVisibility(View.GONE);
        card.addView(hotspotCapBarWrap, new LinearLayout.LayoutParams(-1, -2));

        // Auto-start & Keep-alive switches
        hotspotAutoSwitch = new Kit.SwitchView(c);
        Kit.Row autoRow = k.switchRow(L.t("Start when car powers on"),
                L.t("Turns hotspot on once at each power-up."), hotspotAutoSwitch, true);
        autoRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.hotspotAutoStart(c);
                Prefs.setHotspotAutoStart(c, on);
                refresh();
            }
        });
        autoRow.divider();
        card.addView(autoRow.view, new LinearLayout.LayoutParams(-1, -2));

        hotspotKeepSwitch = new Kit.SwitchView(c);
        Kit.Row keepHotRow = k.switchRow(L.t("Keep hotspot up"),
                L.t("Restarts the hotspot if it drops unexpectedly."), hotspotKeepSwitch, true);
        keepHotRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.hotspotKeepAlive(c);
                Prefs.setHotspotKeepAlive(c, on);
                refresh();
            }
        });
        keepHotRow.divider();
        card.addView(keepHotRow.view, new LinearLayout.LayoutParams(-1, -2));

        // Cellular-bound proxy relay switch (fixes BYD DiLink 3.0 hotspots with no NAT internet route)
        hotspotRelaySwitch = new Kit.SwitchView(c);
        hotspotRelayRow = k.switchRow(L.t("Internet proxy relay"),
                L.t("Turn on if phones connect to car Wi-Fi with no internet."), hotspotRelaySwitch, true);
        hotspotRelayRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.hotspotRelay(c);
                Prefs.setHotspotRelay(c, on);
                if (!on) CellularRelay.stop();
                refresh();
            }
        });
        hotspotRelayRow.divider();
        card.addView(hotspotRelayRow.view, new LinearLayout.LayoutParams(-1, -2));

        // Floating button switch
        hotspotFloatSwitch = new Kit.SwitchView(c);
        Kit.Row floatRow = k.switchRow(L.t("Floating button"),
                L.t("Shows a draggable floating button while hotspot is on."), hotspotFloatSwitch, true);
        floatRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.hotspotFloating(c);
                Prefs.setHotspotFloating(c, on);
                Hotspot.syncOverlay();
                refresh();
            }
        });
        floatRow.divider();
        card.addView(floatRow.view, new LinearLayout.LayoutParams(-1, -2));

        // QR Code & Wi-Fi Info row
        card.addView(k.line(16));
        LinearLayout qrRow = k.row();
        qrRow.setPadding(k.d(30), k.d(10), k.d(16), k.d(10));
        LinearLayout qrText = k.column();
        qrText.addView(k.label(L.t("QR & Wi-Fi info"), 15, Kit.TEXT, Kit.BOLD));
        hotspotInfoDesc = k.label("", 12.5f, Kit.MUTED, Kit.MEDIUM);
        hotspotInfoDesc.setPadding(0, k.d(3), 0, 0);
        qrText.addView(hotspotInfoDesc);
        qrRow.addView(qrText, new LinearLayout.LayoutParams(0, -2, 1f));

        hotspotEditBtn = k.pill(L.t("Edit"), false);
        hotspotEditBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showHotspotEditDialog();
            }
        });
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(-2, k.d(38));
        elp.setMarginStart(k.d(10));
        qrRow.addView(hotspotEditBtn, elp);

        TextView qrBtn = k.pill(L.t("QR Code"), true);
        qrBtn.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                showHotspotQrDialog();
            }
        });
        LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(-2, k.d(38));
        qlp.setMarginStart(k.d(8));
        qrRow.addView(qrBtn, qlp);
        card.addView(qrRow, new LinearLayout.LayoutParams(-1, -2));

        return card;
    }

    private void openOverlayPermissionSetting() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    android.net.Uri.parse("package:" + c.getPackageName()));
            c.startActivity(i);
        } catch (Throwable ignored) {
            host.openSetting();
        }
    }

    private void openUsageAccessSetting() {
        try {
            android.content.Intent i = new android.content.Intent(
                    android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS,
                    android.net.Uri.parse("package:" + c.getPackageName()));
            c.startActivity(i);
            return;
        } catch (Throwable ignored) {
            // some ROMs reject package URI on usage access settings
        }
        try {
            c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS));
        } catch (Throwable ignored) {
            try {
                c.startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));
            } catch (Throwable ignored2) {
                host.openSetting();
            }
        }
    }

    private void openSystemHotspotSettings() {
        String[] actions = new String[]{
            "android.settings.TETHER_SETTINGS",
            android.provider.Settings.ACTION_WIRELESS_SETTINGS,
            android.provider.Settings.ACTION_WIFI_SETTINGS,
            android.provider.Settings.ACTION_SETTINGS
        };
        for (String action : actions) {
            try {
                c.startActivity(new android.content.Intent(action));
                return;
            } catch (Throwable ignored) {
                // try next settings screen
            }
        }
    }

    private android.app.Dialog showKitDialog(View panel, int maxDesignWidth) {
        final android.app.Dialog d = new android.app.Dialog(c);
        d.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        d.setContentView(panel);
        d.setCanceledOnTouchOutside(true);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            int screenW = c.getResources().getDisplayMetrics().widthPixels;
            int targetW = Math.min(k.d(maxDesignWidth), screenW - Ui.dp(c, 36));
            w.setLayout(targetW, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            w.getDecorView().setLayoutDirection(Ui.contentDirection());
        }
        d.show();
        return d;
    }

    private LinearLayout kitDialogPanel() {
        LinearLayout panel = k.column();
        panel.setBackground(Ui.stroke(Kit.LINE, Kit.SHEET, 20 * k.scale, c));
        panel.setPadding(k.d(22), k.d(18), k.d(22), k.d(18));
        return panel;
    }

    private void showHotspotCapDialog() {
        final long curMb = Prefs.hotspotDataCapMb(c);
        final LinearLayout panel = kitDialogPanel();

        // Header row: title + close button
        LinearLayout head = k.row();
        LinearLayout titleCol = k.column();
        titleCol.addView(k.label(L.t("Data limit"), 18, Kit.TEXT, Kit.BOLD));
        final TextView liveValue = k.label(curMb <= 0L ? L.t("Unlimited") : (curMb + " MB"),
                22, curMb <= 0L ? Kit.MUTED : Kit.ACCENT, Kit.BOLD);
        liveValue.setPadding(0, k.d(4), 0, 0);
        titleCol.addView(liveValue);
        head.addView(titleCol, new LinearLayout.LayoutParams(0, -2, 1f));

        final android.app.Dialog[] ref = new android.app.Dialog[1];
        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 20 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(16), k.d(16), Gravity.CENTER));
        close.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        head.addView(close, new LinearLayout.LayoutParams(k.d(38), k.d(38)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        // Quick preset chips (touch-friendly for head unit)
        final long[] presetValues = new long[]{0L, 100L, 500L, 1024L, 2048L, 5120L};
        final String[] presetLabels = new String[]{L.t("Unlimited"), "100 MB", "500 MB", "1 GB", "2 GB", "5 GB"};
        final TextView[] chipViews = new TextView[presetValues.length];

        LinearLayout chipRow1 = k.row();
        LinearLayout chipRow2 = k.row();
        final android.widget.EditText capInput = new android.widget.EditText(c);
        capInput.setSingleLine(true);
        capInput.setBackground(null);
        capInput.setTextColor(Kit.TEXT);
        capInput.setHintTextColor(Kit.MUTED);
        capInput.setHint(L.t("Unlimited"));
        capInput.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 17 * k.scale);
        capInput.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        capInput.setInputType(android.text.InputType.TYPE_CLASS_NUMBER);
        capInput.setPadding(0, 0, 0, 0);
        if (curMb > 0L) capInput.setText(String.valueOf(curMb));

        final Runnable paintChips = () -> {
            String raw = capInput.getText().toString().trim();
            long val = -1L;
            if (raw.isEmpty()) {
                val = 0L;
            } else {
                try { val = Long.parseLong(raw); } catch (NumberFormatException ignored) {}
            }
            if (val <= 0L) {
                liveValue.setText(raw.isEmpty() || val == 0L ? L.t("Unlimited") : raw + " MB");
                liveValue.setTextColor(val == 0L ? Kit.MUTED : Kit.AMBER);
            } else if (val >= 1024L && val % 1024L == 0L) {
                liveValue.setText((val / 1024L) + " GB (" + val + " MB)");
                liveValue.setTextColor(Kit.ACCENT);
            } else {
                liveValue.setText(val + " MB");
                liveValue.setTextColor(Kit.ACCENT);
            }
            for (int i = 0; i < presetValues.length; i++) {
                boolean sel = (val == presetValues[i]);
                chipViews[i].setTextColor(sel ? Kit.ON_ACCENT : Kit.SOFT);
                chipViews[i].setBackground(sel
                        ? Ui.round(Kit.ACCENT, 18 * k.scale, c)
                        : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 18 * k.scale, c));
            }
        };

        for (int i = 0; i < presetValues.length; i++) {
            final long pv = presetValues[i];
            TextView ch = k.label(presetLabels[i], 13, Kit.SOFT, Kit.BOLD);
            ch.setGravity(Gravity.CENTER);
            ch.setSingleLine(true);
            ch.setPadding(k.d(10), 0, k.d(10), 0);
            ch.setOnClickListener(v -> {
                capInput.setText(pv <= 0L ? "" : String.valueOf(pv));
                capInput.setSelection(capInput.getText().length());
                paintChips.run();
            });
            chipViews[i] = ch;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, k.d(38), 1f);
            if (i % 3 != 0) lp.setMarginStart(k.d(8));
            (i < 3 ? chipRow1 : chipRow2).addView(ch, lp);
        }
        panel.addView(chipRow1, k.gap(-1, -2, 0, 14));
        panel.addView(chipRow2, k.gap(-1, -2, 0, 8));

        // Rounded custom MB input box
        TextView inputLbl = k.label(L.t("Data limit (MB)"), 12, Kit.MUTED, Kit.BOLD);
        panel.addView(inputLbl, k.gap(-1, -2, 0, 14));
        LinearLayout inputBox = k.row();
        inputBox.setBackground(Ui.stroke(Kit.LINE, Kit.CODE, 12 * k.scale, c));
        inputBox.setPadding(k.d(14), k.d(10), k.d(14), k.d(10));
        inputBox.addView(capInput, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView unit = k.label("MB", 13, Kit.MUTED, Kit.BOLD);
        unit.setPadding(k.d(8), 0, 0, 0);
        inputBox.addView(unit);
        panel.addView(inputBox, k.gap(-1, -2, 0, 6));

        capInput.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable s) { paintChips.run(); }
        });
        paintChips.run();

        TextView hint = k.label(L.t("Leave empty for no limit. This is a total limit, not a speed limit."),
                12, Kit.MUTED, Kit.MEDIUM);
        hint.setLineSpacing(0, 1.15f);
        panel.addView(hint, k.gap(-1, -2, 0, 10));

        // Action pills
        LinearLayout btns = k.row();
        btns.setGravity(Gravity.END);
        TextView cancelBtn = k.pill(L.t("Cancel"), false);
        cancelBtn.setPadding(k.d(20), 0, k.d(20), 0);
        cancelBtn.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        btns.addView(cancelBtn, new LinearLayout.LayoutParams(-2, k.d(42)));

        TextView saveBtn = k.pill(L.t("Save"), true);
        saveBtn.setPadding(k.d(24), 0, k.d(24), 0);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(-2, k.d(42));
        slp.setMarginStart(k.d(10));
        saveBtn.setOnClickListener(v -> {
            String raw = capInput.getText().toString().trim();
            long mb = 0L;
            if (!raw.isEmpty()) {
                try {
                    mb = Long.parseLong(raw);
                    if (mb < 0L || mb > 10_000_000L) throw new NumberFormatException();
                } catch (NumberFormatException e) {
                    android.widget.Toast.makeText(c, L.t("Enter a valid number of MB"),
                            android.widget.Toast.LENGTH_SHORT).show();
                    return;
                }
            }
            Hotspot.setDataCapMb(c, mb);
            if (ref[0] != null) ref[0].dismiss();
            refresh();
        });
        btns.addView(saveBtn, slp);
        panel.addView(btns, k.gap(-1, -2, 0, 16));

        ref[0] = showKitDialog(panel, 440);
    }

    private void copyToClipboard(String label, String text) {
        try {
            android.content.ClipboardManager cm = (android.content.ClipboardManager)
                    c.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(android.content.ClipData.newPlainText(label, text));
                android.widget.Toast.makeText(c, L.t("Copied"), android.widget.Toast.LENGTH_SHORT).show();
            }
        } catch (Throwable ignored) {
            // clipboard unavailable
        }
    }

    private void showHotspotQrDialog() {
        final Hotspot.Snapshot s = Hotspot.snapshot();
        final String payload = QrCode.wifiPayload(s.ssid, s.password, s.open);
        if (payload.isEmpty()) {
            showHotspotEditDialog();
            return;
        }
        if (!s.credentialsConfirmed) {
            Ui.show(new android.app.AlertDialog.Builder(c)
                    .setTitle(L.t("Unverified Wi-Fi info"))
                    .setMessage(L.t("This hotspot configuration has not been confirmed by the car yet. Show QR using the saved value anyway?"))
                    .setNeutralButton(L.t("Edit"), (d, w) -> showHotspotEditDialog())
                    .setNegativeButton(L.t("Cancel"), null)
                    .setPositiveButton(L.t("Show saved QR"), (d, w) -> presentHotspotQrDialog(s, payload, false)));
            return;
        }
        presentHotspotQrDialog(s, payload, true);
    }

    private void presentHotspotQrDialog(Hotspot.Snapshot s, String payload, boolean verified) {
        final android.app.Dialog[] ref = new android.app.Dialog[1];
        LinearLayout panel = kitDialogPanel();

        // Header
        LinearLayout head = k.row();
        TextView title = k.label(verified ? L.t("Scan to connect") : L.t("Saved QR (unverified)"),
                18, Kit.TEXT, Kit.BOLD);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 20 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(16), k.d(16), Gravity.CENTER));
        close.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        head.addView(close, new LinearLayout.LayoutParams(k.d(38), k.d(38)));
        panel.addView(head, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout body = k.column();
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        if (!verified) {
            TextView warn = k.label(L.t("Not confirmed by the car yet"), 12.5f, Kit.AMBER, Kit.BOLD);
            warn.setPadding(0, k.d(8), 0, k.d(8));
            body.addView(warn);
        }

        FrameLayout frame = new FrameLayout(c);
        frame.setPadding(k.d(12), k.d(12), k.d(12), k.d(12));
        frame.setBackground(Ui.round(0xFFFFFFFF, 16 * k.scale, c));
        HotspotOverlay.QrView qv = new HotspotOverlay.QrView(c);
        qv.setPayload(payload);
        int px = k.d(210);
        frame.addView(qv, new FrameLayout.LayoutParams(px, px));
        body.addView(frame, k.gap(-2, -2, 0, 12));

        // Credentials pill box
        LinearLayout infoBox = k.row();
        infoBox.setBackground(Ui.stroke(Kit.LINE, Kit.CODE, 14 * k.scale, c));
        infoBox.setPadding(k.d(14), k.d(10), k.d(14), k.d(10));
        LinearLayout credCol = k.column();
        credCol.addView(k.label(s.ssid, 16, Kit.TEXT, Kit.BOLD));
        String passLine = s.open ? L.t("Open network")
                : s.password.isEmpty() ? L.t("Password not set") : s.password;
        TextView passView = k.label(passLine, 13.5f, Kit.MUTED, Kit.MEDIUM);
        passView.setTypeface(Typeface.MONOSPACE);
        passView.setPadding(0, k.d(3), 0, 0);
        credCol.addView(passView);
        infoBox.addView(credCol, new LinearLayout.LayoutParams(0, -2, 1f));
        if (!s.ip.isEmpty()) {
            TextView ipBadge = k.label(s.ip, 12, Kit.ACCENT, Kit.BOLD);
            ipBadge.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            ipBadge.setTextDirection(View.TEXT_DIRECTION_LTR);
            ipBadge.setPadding(k.d(10), k.d(5), k.d(10), k.d(5));
            ipBadge.setBackground(Ui.round(Kit.ACCENT_SOFT, 10 * k.scale, c));
            infoBox.addView(ipBadge);
        }
        body.addView(infoBox, k.gap(-1, -2, 0, 14));
        panel.addView(body, new LinearLayout.LayoutParams(-1, -2));

        // Action pills
        LinearLayout btns = k.row();
        btns.setGravity(Gravity.END);
        if (verified && !s.ssid.isEmpty()) {
            TextView copyName = k.pill(L.t("Copy name"), false);
            copyName.setOnClickListener(v -> copyToClipboard("ssid", s.ssid));
            btns.addView(copyName, new LinearLayout.LayoutParams(-2, k.d(40)));
            if (!s.open) {
                TextView copyPass = k.pill(L.t("Copy password"), false);
                copyPass.setOnClickListener(v -> copyToClipboard("wifi", s.password));
                LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(-2, k.d(40));
                plp.setMarginStart(k.d(8));
                btns.addView(copyPass, plp);
            }
        } else {
            TextView editBtn = k.pill(L.t("Edit"), false);
            editBtn.setOnClickListener(v -> {
                if (ref[0] != null) ref[0].dismiss();
                showHotspotEditDialog();
            });
            btns.addView(editBtn, new LinearLayout.LayoutParams(-2, k.d(40)));
        }
        TextView okBtn = k.pill(L.t("OK"), true);
        okBtn.setPadding(k.d(22), 0, k.d(22), 0);
        LinearLayout.LayoutParams olp = new LinearLayout.LayoutParams(-2, k.d(40));
        olp.setMarginStart(k.d(8));
        okBtn.setOnClickListener(v -> { if (ref[0] != null) ref[0].dismiss(); });
        btns.addView(okBtn, olp);
        panel.addView(btns, k.gap(-1, -2, 0, 14));

        ref[0] = showKitDialog(panel, 400);
    }

    private void showHotspotEditDialog() {
        Hotspot.Snapshot s = Hotspot.snapshot();
        LinearLayout form = k.column();
        form.setPadding(k.d(20), k.d(12), k.d(20), k.d(4));

        form.addView(k.label(L.t("Hotspot name (SSID)"), 13, Kit.MUTED, Kit.BOLD));
        final android.widget.EditText ssidInput = new android.widget.EditText(c);
        ssidInput.setSingleLine(true);
        ssidInput.setText(s.ssid);
        form.addView(ssidInput, new LinearLayout.LayoutParams(-1, -2));

        TextView passLbl = k.label(L.t("Password (8-63 characters)"), 13, Kit.MUTED, Kit.BOLD);
        passLbl.setPadding(0, k.d(10), 0, 0);
        form.addView(passLbl);
        final android.widget.EditText passInput = new android.widget.EditText(c);
        passInput.setSingleLine(true);
        passInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        passInput.setText(s.password);
        form.addView(passInput, new LinearLayout.LayoutParams(-1, -2));

        final android.widget.CheckBox showPassBox = new android.widget.CheckBox(c);
        showPassBox.setText(L.t("Show password"));
        showPassBox.setOnCheckedChangeListener((btn, checked) -> {
            int pos = passInput.getSelectionEnd();
            passInput.setInputType(android.text.InputType.TYPE_CLASS_TEXT | (checked
                    ? android.text.InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                    : android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD));
            if (pos >= 0) passInput.setSelection(Math.min(pos, passInput.getText().length()));
        });
        form.addView(showPassBox, k.gap(-1, -2, 0, 4));

        final android.widget.CheckBox openBox = new android.widget.CheckBox(c);
        openBox.setText(L.t("Open network (no password)"));
        openBox.setChecked(s.open);
        openBox.setOnCheckedChangeListener((btn, checked) -> {
            passInput.setEnabled(!checked);
            showPassBox.setEnabled(!checked);
        });
        passInput.setEnabled(!s.open);
        showPassBox.setEnabled(!s.open);
        form.addView(openBox, k.gap(-1, -2, 0, 4));

        final android.app.AlertDialog dialog = Ui.show(new android.app.AlertDialog.Builder(c)
                .setTitle(L.t("Hotspot Wi-Fi info"))
                .setView(form)
                .setNegativeButton(L.t("Cancel"), null)
                .setPositiveButton(L.t("Save"), null));
        dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            final String ssid = ssidInput.getText().toString().trim();
            final String pass = passInput.getText().toString();
            final boolean open = openBox.isChecked();
            String err = HotspotStats.validateCredentials(ssid, pass, open);
            if (err != null) {
                String msg = "empty_ssid".equals(err) ? L.t("Enter a hotspot name")
                        : "ssid_too_long".equals(err) ? L.t("Hotspot name must be 32 bytes or less")
                        : "invalid_chars".equals(err) ? L.t("Unsupported control characters")
                        : L.t("Password must be 8-63 characters");
                android.widget.Toast.makeText(c, msg, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            if (open) {
                Ui.show(new android.app.AlertDialog.Builder(c)
                        .setTitle(L.t("Open network warning"))
                        .setMessage(L.t("Anyone nearby can connect and use the car's SIM data without a password."))
                        .setNegativeButton(L.t("Cancel"), null)
                        .setPositiveButton(L.t("Use open network"), (cd, cw) -> {
                            String saveErr = Hotspot.saveCredentials(c, ssid, "", true);
                            if ("busy".equals(saveErr)) {
                                android.widget.Toast.makeText(c, L.t("Saving..."), android.widget.Toast.LENGTH_SHORT).show();
                                return;
                            }
                            dialog.dismiss();
                            refresh();
                        }));
                return;
            }
            String saveErr = Hotspot.saveCredentials(c, ssid, pass, false);
            if ("busy".equals(saveErr)) {
                android.widget.Toast.makeText(c, L.t("Saving..."), android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
            dialog.dismiss();
            refresh();
        });
    }

    private View roamingCard() {
        LinearLayout card = k.card();

        LinearLayout big = k.row();
        big.setPadding(k.d(16), 0, k.d(16), 0);
        LinearLayout text = k.column();
        text.addView(k.label(L.t("Data roaming"), 17, Kit.TEXT, Kit.BOLD));
        roamState = k.label("", 13, Kit.MUTED, Kit.BOLD);
        roamState.setPadding(0, k.d(2), 0, 0);
        text.addView(roamState);
        big.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        roamSwitch = new Kit.SwitchView(c);
        big.addView(roamSwitch, new LinearLayout.LayoutParams(k.d(60), k.d(34)));
        big.setMinimumHeight(k.d(60));
        big.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = shownRoaming() != 1;
                if (!on) Prefs.setKeepRoaming(c, false); // otherwise it would be switched back on within a minute
                Tweaks.setRoaming(c, on, "switch");
                refresh();
            }
        });
        card.addView(big, new LinearLayout.LayoutParams(-1, -2));

        keepRoamSwitch = new Kit.SwitchView(c);
        Kit.Row keep = k.switchRow(L.t("Keep data roaming on"),
                L.t("Re-applied at start-up and whenever the car switches it off."), keepRoamSwitch, true);
        keep.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.keepRoaming(c);
                Prefs.setKeepRoaming(c, on);
                if (on) Tweaks.ensureRoaming(c, true, "switched on");
                refresh();
            }
        });
        keep.divider();
        card.addView(keep.view, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private View cloudCard() {
        cloud = new ActionView(L.t("Connect to BYD cloud"),
                L.t("Links the car to BYD's server over any network, for the phone app."),
                L.t("Connect now"), L.t("Connecting..."), L.t("Request sent"));
        cloud.button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Tweaks.connectCloud(c);
                refresh();
            }
        });
        return cloud.card;
    }

    private View avasCard() {
        avas = new ActionView(L.t("AVAS (external EV sound)"),
                L.t("Turns the car's external EV sound (AVAS) off, the same switch as in the control center"),
                L.t("Turn off now"), L.t("Turning off..."), L.t("Turned off"));
        avas.button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Tweaks.avasOff(c);
                refresh();
            }
        });
        keepAvasSwitch = new Kit.SwitchView(c);
        Kit.Row keep = k.switchRow(L.t("Keep AVAS off"),
                L.t("Turned off at every start-up and whenever the car is switched on."), keepAvasSwitch, true);
        keep.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                boolean on = !Prefs.keepAvasOff(c);
                Prefs.setKeepAvasOff(c, on);
                if (on) Tweaks.avasStart(c, "switched on", true);
                refresh();
            }
        });
        keep.divider();
        avas.card.addView(keep.view, new LinearLayout.LayoutParams(-1, -2));
        return avas.card;
    }

    private View modemCard() {
        modem = new ActionView(L.t("Modem reboot"),
                L.t("A full modem reboot using AT commands (AT+CFUN=1,1). The mobile connection drops for about "
                        + "a minute."),
                L.t("Reboot now"), L.t("Rebooting..."), L.t("Rebooted"));
        modem.button.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                host.confirmModemReboot();
            }
        });
        autoModemSwitch = new Kit.SwitchView(c);
        Kit.Row auto = k.switchRow(L.t("Reboot automatically"),
                L.t("When the mobile connections APN2 and APN3 are both down and there is no signal."),
                autoModemSwitch, true);
        auto.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setAutoModemReboot(c, !Prefs.autoModemReboot(c));
                Tweaks.autoModemChanged();
                refresh();
            }
        });
        auto.divider();
        modem.card.addView(auto.view, new LinearLayout.LayoutParams(-1, -2));
        return modem.card;
    }

    private View blindSpotCard() {
        LinearLayout card = k.card();
        blindCard = card;

        LinearLayout big = k.row();
        big.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));
        LinearLayout text = k.column();
        text.addView(k.label(L.t("Blind-spot cameras"), 17, Kit.TEXT, Kit.BOLD));
        TextView desc = k.label(L.t("Shows the side camera in a window while a turn signal is on."), 12.5f, Kit.MUTED, Kit.MEDIUM);
        desc.setPadding(0, k.d(3), 0, 0);
        text.addView(desc);
        blindState = k.label("", 13, Kit.MUTED, Kit.BOLD);
        blindState.setPadding(0, k.d(3), 0, 0);
        text.addView(blindState);
        big.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
        blindSwitch = new Kit.SwitchView(c);
        big.addView(blindSwitch, new LinearLayout.LayoutParams(k.d(60), k.d(34)));
        big.setMinimumHeight(k.d(60));
        big.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBlindSpot(c, !Prefs.blindSpot(c));
                BlindSpot.sync(c);
                refresh();
            }
        });
        card.addView(big, new LinearLayout.LayoutParams(-1, -2));

        // the camera and the right to draw over other apps can only be given through the debugging service
        blindAllowRow = k.buttonRow(L.t("Needs permission"),
                L.t("The camera, and drawing over other apps, are given through the car's network debugging."),
                L.t("Allow"), true);
        blindAllowRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Tweaks.allowBlindSpot(c);
                refresh();
            }
        });
        blindAllowRow.divider();
        card.addView(blindAllowRow.view, new LinearLayout.LayoutParams(-1, -2));

        // everything under the switch folds away while the cameras are off
        blindOptions = k.column();
        card.addView(blindOptions, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout pick = k.row();
        pick.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));
        pick.addView(k.label(L.t("Picture"), 15, Kit.TEXT, Kit.BOLD), new LinearLayout.LayoutParams(0, -2, 1f));
        blindViews = k.row();
        pick.addView(blindViews);
        blindOptions.addView(k.line(16));
        blindOptions.addView(pick, new LinearLayout.LayoutParams(-1, -2));

        blindParkSwitch = new Kit.SwitchView(c);
        Kit.Row park = k.switchRow(L.t("Fisheye while parked"),
                L.t("In P the picture is the fisheye, whatever the Picture is set to."), blindParkSwitch, true);
        park.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBlindSpotFisheyeInPark(c, !Prefs.blindSpotFisheyeInPark(c));
                refresh();
            }
        });
        park.divider();
        blindOptions.addView(park.view, new LinearLayout.LayoutParams(-1, -2));

        blindClusterSwitch = new Kit.SwitchView(c);
        blindClusterRow = k.switchRow(L.t("On the instrument cluster"),
                L.t("The left signal's picture goes to the cluster, the right one stays on this screen. In gear D "
                        + "it can cover part of the car's own Left Rear view. Needs the Vehicle data link."),
                blindClusterSwitch, true);
        blindClusterRow.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBlindSpotCluster(c, !Prefs.blindSpotCluster(c));
                refresh();
            }
        });
        blindClusterRow.divider();
        blindOptions.addView(blindClusterRow.view, new LinearLayout.LayoutParams(-1, -2));

        // only at the speeds between the two knobs of the slider under it
        blindSpeedSwitch = new Kit.SwitchView(c);
        Kit.Row speed = k.switchRow(L.t("Show cameras only within a speed range"),
                L.t("The pictures only show at speeds between the two knobs. In P they always show."), blindSpeedSwitch, true);
        speed.onClick(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBlindSpotSpeedLimit(c, !Prefs.blindSpotSpeedLimit(c));
                refresh();
                if (Prefs.blindSpotSpeedLimit(c)) {
                    // the slider has just appeared under the switch: scroll it into view
                    blindSpeedBox.post(new Runnable() {
                        @Override public void run() {
                            blindSpeedBox.requestRectangleOnScreen(
                                    new android.graphics.Rect(0, 0, blindSpeedBox.getWidth(), blindSpeedBox.getHeight()));
                        }
                    });
                }
            }
        });
        speed.divider();
        blindOptions.addView(speed.view, new LinearLayout.LayoutParams(-1, -2));

        blindSpeedBox = k.column();
        blindSpeedBox.setPadding(k.d(30), k.d(2), k.d(16), k.d(10));
        blindSpeedValue = k.label("", 17, Kit.ACCENT, Kit.BOLD);
        blindSpeedBox.addView(blindSpeedValue);
        blindSpeedSlider = new Kit.SpeedSlider(c);
        blindSpeedSlider.setListener(new Kit.SpeedSlider.Listener() {
            @Override public void onChange(int min, int max) {
                Prefs.setBlindSpotSpeedRange(c, min, max);
                blindSpeedValue.setText(speedRangeText(min, max));
            }
        });
        blindSpeedBox.addView(blindSpeedSlider, new LinearLayout.LayoutParams(-1, -2));
        blindOptions.addView(blindSpeedBox, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    /** The range of the slider in words: "Any speed", "Up to 60 km/h", "40 km/h and above" or "10 - 60 km/h". */
    private static String speedRangeText(int min, int max) {
        boolean open = max >= SpeedRange.TOP;
        if (min <= 0 && open) return L.t("Any speed");
        if (min <= 0) return L.f("Up to %d km/h", max);
        if (open) return L.f("%d km/h and above", min);
        return L.f("%1$d - %2$d km/h", min, max);
    }

    /** One choice of the picture: the selected one carries the accent tint. */
    private TextView chip(String text, boolean selected, View.OnClickListener l) {
        TextView t = k.label(text, 14, selected ? Kit.ACCENT : Kit.SOFT, Kit.BOLD);
        t.setGravity(Gravity.CENTER);
        t.setSingleLine(true);
        t.setMinHeight(k.d(36));
        t.setPadding(k.d(16), 0, k.d(16), 0);
        t.setBackground(Ui.round(selected ? Kit.ACCENT_SOFT : Kit.NEUTRAL_BG, 18 * k.scale, c));
        t.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMarginStart(k.d(8));
        t.setLayoutParams(lp);
        return t;
    }

    private View.OnClickListener pickView(final int view) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) {
                Prefs.setBlindSpotView(c, view);
                refresh();
            }
        };
    }

    private View connectionCard() {
        LinearLayout card = k.card();
        card.setPadding(k.d(16), k.d(14), k.d(16), k.d(14));
        card.addView(k.label(L.t("Connection"), 13, Kit.MUTED, Kit.BOLD));

        // cellular (the roaming setting itself is the first card on the left)
        LinearLayout r2 = k.row();
        r2.setGravity(Gravity.TOP);
        dotCell = dot();
        r2.addView(dotCell, dotParams());
        LinearLayout t2 = k.column();
        LinearLayout h2 = k.row();
        h2.addView(k.label(L.t("Cellular"), 12.5f, Kit.MUTED, Kit.MEDIUM));
        connBadge = k.label(L.t("Roaming"), 11.5f, Kit.AMBER, Kit.BOLD);
        connBadge.setPadding(k.d(7), k.d(1), k.d(7), k.d(1));
        connBadge.setBackground(Ui.round(0x29F2B24C, 8 * k.scale, c));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, -2);
        blp.setMarginStart(k.d(8));
        h2.addView(connBadge, blp);
        t2.addView(h2);
        connCell = k.label("", 16, Kit.TEXT, Kit.BOLD);
        t2.addView(connCell);
        connCellNote = k.label("", 12.5f, Kit.MUTED, Kit.MEDIUM);
        t2.addView(connCellNote);
        r2.addView(t2);
        card.addView(r2, k.gap(-1, -2, 0, 12));
        card.addView(thinLine(), k.gap(-1, 1, 0, 12));

        // the radio and the car's two mobile connections (read by the helper)
        LinearLayout rn = k.row();
        rn.setGravity(Gravity.TOP);
        dotNet = dot();
        rn.addView(dotNet, dotParams());
        LinearLayout tn = k.column();
        tn.addView(k.label(L.t("Mobile network"), 12.5f, Kit.MUTED, Kit.MEDIUM));
        connNet = k.label("", 16, Kit.TEXT, Kit.BOLD);
        tn.addView(connNet);
        rn.addView(tn);
        card.addView(rn, k.gap(-1, -2, 0, 12));
        card.addView(thinLine(), k.gap(-1, 1, 0, 12));

        LinearLayout ra = k.row();
        ra.setGravity(Gravity.TOP);
        dotApn = dot();
        ra.addView(dotApn, dotParams());
        LinearLayout both = k.row();
        both.setGravity(Gravity.TOP);
        LinearLayout c2 = k.column();
        c2.addView(k.label("APN2", 12.5f, Kit.MUTED, Kit.MEDIUM));
        connApn2 = k.label("", 16, Kit.TEXT, Kit.BOLD);
        c2.addView(connApn2);
        both.addView(c2, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout c3 = k.column();
        c3.addView(k.label("APN3", 12.5f, Kit.MUTED, Kit.MEDIUM));
        connApn3 = k.label("", 16, Kit.TEXT, Kit.BOLD);
        c3.addView(connApn3);
        both.addView(c3, new LinearLayout.LayoutParams(0, -2, 1f));
        ra.addView(both, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(ra, k.gap(-1, -2, 0, 12));
        connRaw = k.label("", 11, Kit.MUTED, Kit.REGULAR);
        connRaw.setTypeface(Typeface.MONOSPACE);
        connRaw.setTextDirection(View.TEXT_DIRECTION_LTR);
        card.addView(connRaw, k.gap(-1, -2, 0, 6));
        card.addView(thinLine(), k.gap(-1, 1, 0, 12));

        // apps
        LinearLayout r3 = k.row();
        r3.setGravity(Gravity.TOP);
        View dotApps = dot();
        setDot(dotApps, Kit.BLUE);
        r3.addView(dotApps, dotParams());
        LinearLayout t3 = k.column();
        t3.addView(k.label(L.t("Apps use"), 12.5f, Kit.MUTED, Kit.MEDIUM));
        connApps = k.label("", 16, Kit.TEXT, Kit.BOLD);
        t3.addView(connApps);
        r3.addView(t3);
        card.addView(r3, k.gap(-1, -2, 0, 12));
        return card;
    }

    private View thinLine() {
        View v = new View(c);
        v.setBackgroundColor(Kit.LINE);
        return v;
    }

    private View dot() {
        View v = new View(c);
        setDot(v, Kit.DOT_OFF);
        return v;
    }

    private void setDot(View v, int color) {
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        v.setBackground(g);
    }

    private LinearLayout.LayoutParams dotParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(k.d(8), k.d(8));
        lp.topMargin = k.d(7);
        lp.setMarginEnd(k.d(10));
        return lp;
    }

    // ---- the Details sheet -----------------------------------------------------------------------------
    private FrameLayout detailsSheet() {
        FrameLayout overlay = new FrameLayout(c);
        overlay.setBackgroundColor(Kit.SCRIM);
        overlay.setVisibility(View.GONE);
        overlay.setClickable(true);
        final FrameLayout self = overlay;
        overlay.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                self.setVisibility(View.GONE);
            }
        });

        LinearLayout panel = k.column();
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Kit.SHEET);
        float r = 20 * k.scale * c.getResources().getDisplayMetrics().density;
        bg.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        panel.setBackground(bg);
        panel.setPadding(k.d(22), k.d(8), k.d(22), k.d(14));
        panel.setClickable(true); // taps on the sheet itself do not close it

        LinearLayout top = k.row();
        top.addView(k.label(L.t("Details"), 18, Kit.TEXT, Kit.BOLD), new LinearLayout.LayoutParams(0, -2, 1f));
        FrameLayout close = new FrameLayout(c);
        close.setBackground(Ui.round(Kit.NEUTRAL_BG, 22 * k.scale, c));
        close.addView(new Kit.IconView(c, Kit.IconView.CLOSE, Kit.SOFT),
                new FrameLayout.LayoutParams(k.d(18), k.d(18), Gravity.CENTER));
        close.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                self.setVisibility(View.GONE);
            }
        });
        top.addView(close, new LinearLayout.LayoutParams(k.d(44), k.d(44)));
        panel.addView(top, new LinearLayout.LayoutParams(-1, k.d(48)));

        LinearLayout two = new LinearLayout(c);
        two.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout explain = k.column();
        addExplain(explain, L.t("How changes are made"),
                L.t("Changes go through the car's network debugging, so the Vehicle data link must be turned on "
                        + "in Setting."));
        addExplain(explain, L.t("Floating telemetry"),
                L.t("Shows a draggable floating HUD with customizable live vehicle metrics (battery temperature, "
                        + "motor power, consumption, battery level, cell voltage, speed, and trip stats) over other "
                        + "apps. Tap the capsule to expand full details and quick customization. Always hides when "
                        + "the screen turns off. Automatic hiding for reverse gear and turn-signal cameras requires "
                        + "the Vehicle data link to be turned on in Setting."));
        addExplain(explain, L.t("Wi-Fi Hotspot"),
                L.t("Turns the car's Wi-Fi hotspot on or off to share the car's SIM internet. While on, a "
                        + "draggable floating button stays on screen with live shared data usage, IP address "
                        + "and a Wi-Fi QR code to scan and connect."));
        addExplain(explain, L.t("Keep data roaming on"),
                L.t("Applied at start-up, whenever the data link helper starts, and again within a minute if the "
                        + "car switches it off."));
        addExplain(explain, L.t("Keep AVAS off"),
                L.t("Applied at start-up and whenever the ignition comes on, and checked again for 90 seconds, "
                        + "because the car can bring it back on shortly after it starts. At other times it is left "
                        + "alone."));
        addExplain(explain, L.t("Modem reboot"),
                L.t("Restarts the modem with AT commands, as Engineer Mode's AT Command Tool does. The line under "
                        + "the button says how long LTE took to come back."));
        addExplain(explain, L.t("Blind-spot cameras"),
                L.t("While a turn signal is on, the camera on that side is shown in a window next to the car's own "
                        + "blind-spot window, and stays a moment after the signal goes off. A tap on it closes it, "
                        + "and it can be dragged anywhere on the screen. "
                        + "The turn signal is read through the Vehicle data link. Side view is the car's own side "
                        + "view, rebuilt; Fisheye is the camera's picture as it comes, and in P it can be used "
                        + "whatever Picture says. On the cluster, the left "
                        + "signal's picture is shown there instead. With the speed range on, the pictures only "
                        + "show at speeds between the two knobs, except in P, where they always show."));
        addExplain(explain, L.t("Reboot automatically"),
                L.t("Runs the reboot by itself when APN2 and APN3 have both been down and the modem has had no "
                        + "signal for about 2.5 minutes: at most 3 times in a row, 15 minutes apart."));
        two.addView(explain, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout cmds = k.column();
        cmds.addView(k.label(L.t("Commands"), 12.5f, Kit.MUTED, Kit.BOLD));
        addCommand(cmds, L.t("Floating telemetry"), Hotspot.overlayPermissionCommand(c));
        addCommand(cmds, L.t("Wi-Fi Hotspot"),
                Hotspot.toolCommandText() + "\n" + Hotspot.permissionCommandText(c));
        addCommand(cmds, L.t("Data roaming"),
                Tweaks.ROAMING_COMMAND + "\n" + Tweaks.ROAMING_OFF_COMMAND);
        addCommand(cmds, L.t("Connect to BYD cloud"), Tweaks.CLOUD_COMMAND);
        addCommand(cmds, L.t("AVAS (external EV sound)"), Tweaks.AVAS_CALL);
        addCommand(cmds, L.t("Modem reboot"), Tweaks.MODEM_AT);
        addCommand(cmds, L.t("Blind-spot cameras"), Tweaks.blindSpotCommandText(c));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(k.d(290), -2);
        clp.setMarginStart(k.d(24));
        two.addView(cmds, clp);

        ScrollView sc = new ScrollView(c);
        sc.setVerticalScrollBarEnabled(false);
        sc.addView(two, new ViewGroup.LayoutParams(-1, -2));
        int maxH = (int) (c.getResources().getDisplayMetrics().heightPixels * 0.62f);
        panel.addView(sc, new LinearLayout.LayoutParams(-1, maxH));

        overlay.addView(panel, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        return overlay;
    }

    private void addExplain(LinearLayout into, String head, String text) {
        TextView h = k.label(head, 12.5f, Kit.MUTED, Kit.BOLD);
        TextView b = k.label(text, 13.5f, Kit.SOFT, Kit.MEDIUM);
        b.setPadding(0, k.d(4), 0, 0);
        b.setLineSpacing(0, 1.15f);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = k.d(into.getChildCount() == 0 ? 6 : 14);
        into.addView(h, lp);
        into.addView(b);
    }

    private void addCommand(LinearLayout into, String name, String command) {
        TextView n = k.label(name, 12.5f, Kit.MUTED, Kit.MEDIUM);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = k.d(10);
        into.addView(n, lp);
        TextView cmd = k.label(command, 12.5f, 0xFFCFEFEA, Kit.REGULAR);
        cmd.setTypeface(Typeface.MONOSPACE);
        cmd.setTextDirection(View.TEXT_DIRECTION_LTR);
        cmd.setPadding(k.d(12), k.d(9), k.d(12), k.d(9));
        cmd.setBackground(Ui.round(Kit.CODE, 10 * k.scale, c));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(-1, -2);
        clp.topMargin = k.d(4);
        into.addView(cmd, clp);
    }

    // ---- keeping the page current -----------------------------------------------------------------------
    /** The roaming value to show: the one being set while a change is running, else the live setting. */
    private int shownRoaming() {
        return Tweaks.ROAMING.state == Tweaks.Action.BUSY && Tweaks.roamingTarget >= 0
                ? Tweaks.roamingTarget : Tweaks.roamingState(c);
    }

    /** The hotspot state to show: the target while toggling, else the live hotspot snapshot. */
    private boolean shownHotspotOn() {
        return Hotspot.ACTION.state == Tweaks.Action.BUSY && Hotspot.targetState >= 0
                ? Hotspot.targetState == 1 : Hotspot.snapshot().enabled;
    }

    private void refreshHotspot() {
        Hotspot.Snapshot s = Hotspot.snapshot();
        boolean on = shownHotspotOn();
        hotspotSwitch.setOn(on);
        if (Hotspot.ACTION.state == Tweaks.Action.BUSY) {
            hotspotState.setText(Hotspot.targetState == 1 ? L.t("Starting...") : L.t("Stopping..."));
            hotspotState.setTextColor(Kit.AMBER);
        } else if (Hotspot.ACTION.state == Tweaks.Action.FAILED) {
            hotspotState.setText(Hotspot.ACTION.detail);
            hotspotState.setTextColor(Kit.AMBER);
        } else if (s.apState == HotspotTool.AP_STATE_ENABLING) {
            hotspotState.setText(L.t("Starting..."));
            hotspotState.setTextColor(Kit.AMBER);
        } else if (s.apState == HotspotTool.AP_STATE_DISABLING) {
            hotspotState.setText(L.t("Stopping..."));
            hotspotState.setTextColor(Kit.AMBER);
        } else if (s.enabled) {
            String label = s.ssidConfirmed && !s.ssid.isEmpty() ? L.t("On") + " · " + s.ssid : L.t("On");
            hotspotState.setText(label);
            hotspotState.setTextColor(Kit.ACCENT);
        } else if (s.apState < 0) {
            hotspotState.setText(L.t("Unknown"));
            hotspotState.setTextColor(Kit.MUTED);
        } else {
            hotspotState.setText(L.t("Off"));
            hotspotState.setTextColor(Kit.MUTED);
        }

        hotspotSysRow.setVisible(Hotspot.ACTION.state == Tweaks.Action.FAILED
                || Hotspot.CONFIG_ACTION.state == Tweaks.Action.FAILED);

        boolean needsOverlay = Prefs.hotspotFloating(c) && !Hotspot.canDrawOverlay(c);
        hotspotAllowRow.setVisible(needsOverlay);
        TextView allowPill = (TextView) hotspotAllowRow.control;
        allowPill.setText(Hotspot.PERM_ACTION.state == Tweaks.Action.BUSY ? L.t("Allowing...")
                : Hotspot.PERM_ACTION.state == Tweaks.Action.OK ? L.t("Allowed") : L.t("Allow"));
        hotspotAllowRow.setDesc(Hotspot.PERM_ACTION.state == Tweaks.Action.FAILED ? Hotspot.PERM_ACTION.detail
                : L.t("Allow drawing over other apps so the floating hotspot button can appear."));

        hotspotLiveBox.setVisibility(s.enabled ? View.VISIBLE : View.GONE);
        if (s.enabled) {
            String ipStr = s.ip.isEmpty() ? "--" : s.ip;
            hotspotIpValue.setText(s.iface.isEmpty() ? ipStr : ipStr + " (" + s.iface + ")");
            if (s.clients > 0) {
                hotspotClientsValue.setText(L.f("~%d connected", s.clients));
                hotspotClientsValue.setVisibility(View.VISIBLE);
            } else {
                hotspotClientsValue.setVisibility(View.GONE);
            }
            hotspotDataValue.setText(HotspotStats.formatBytes(s.totalBytes));
            hotspotRateValue.setText(HotspotStats.formatRate(s.rateBytesPerSec));
            String breakdown = "↓ " + HotspotStats.formatBytes(s.txBytes)
                    + "   ↑ " + HotspotStats.formatBytes(s.rxBytes);
            if (s.mobileFallback) breakdown += "  ·  " + L.t("Est. mobile");
            hotspotBreakValue.setText(breakdown);
        }

        long capMb = Prefs.hotspotDataCapMb(c);
        TextView capPill = (TextView) hotspotCapRow.control;
        if (capMb <= 0L) {
            capPill.setText(L.t("Unlimited"));
            hotspotCapRow.setDesc(L.t("Leave empty for no limit. This is a total limit, not a speed limit."));
            hotspotCapBarWrap.setVisibility(View.GONE);
        } else {
            double usedBytes = s.totalUsedBytes;
            double capBytes = capMb * (double) HotspotStats.DataCap.BYTES_PER_MB;
            float frac = (float) Math.min(1.0, Math.max(0.0, usedBytes / Math.max(1.0, capBytes)));
            capPill.setText(capMb + " MB");
            if (s.capTripped) {
                hotspotCapRow.setDesc(L.f("Data limit reached (%s MB) — hotspot turned off.", String.valueOf(capMb)));
            } else {
                hotspotCapRow.setDesc(L.f("Total limit %1$s / %2$s MB. Turns hotspot off when reached.",
                        HotspotStats.formatBytes(s.totalUsedBytes), String.valueOf(capMb)));
            }
            hotspotCapBarWrap.setVisibility(View.VISIBLE);
            hotspotCapBarFill.setBackground(Ui.round(s.capTripped || frac >= 0.85f ? Kit.AMBER : Kit.ACCENT,
                    3 * k.scale, c));
            View track = (View) hotspotCapBarFill.getParent();
            int trackW = track.getWidth();
            if (trackW > 0) {
                int fillW = Math.round(trackW * frac);
                if (fillW < k.d(4) && frac > 0f) fillW = k.d(4);
                ViewGroup.LayoutParams flp = hotspotCapBarFill.getLayoutParams();
                if (flp.width != fillW) {
                    flp.width = fillW;
                    hotspotCapBarFill.setLayoutParams(flp);
                }
            } else {
                final float f = frac;
                track.post(() -> {
                    int w = track.getWidth();
                    if (w <= 0) return;
                    int fw = Math.round(w * f);
                    if (fw < k.d(4) && f > 0f) fw = k.d(4);
                    ViewGroup.LayoutParams lp = hotspotCapBarFill.getLayoutParams();
                    lp.width = fw;
                    hotspotCapBarFill.setLayoutParams(lp);
                });
            }
        }

        hotspotAutoSwitch.setOn(Prefs.hotspotAutoStart(c));
        hotspotKeepSwitch.setOn(Prefs.hotspotKeepAlive(c));

        boolean relayOn = Prefs.hotspotRelay(c);
        hotspotRelaySwitch.setOn(relayOn);
        if (!relayOn) {
            hotspotRelayRow.setDesc(L.t("Turn on if phones connect to car Wi-Fi with no internet."));
        } else if (s.relayActive && s.relayHasCellular) {
            hotspotRelayRow.setDesc(L.f("1. Wi-Fi > (i) > Configure Proxy > Manual  2. %s  3. Save. Phone may still show \"No Internet\" because checks ignore proxies.", s.relayEndpoint));
        } else if (s.relayActive) {
            hotspotRelayRow.setDesc(L.f("Proxy %s · waiting for cellular...", s.relayEndpoint));
        } else if (s.enabled) {
            hotspotRelayRow.setDesc(L.t("Starting proxy relay..."));
        } else {
            hotspotRelayRow.setDesc(L.t("Will start with hotspot (port 8121)."));
        }

        hotspotFloatSwitch.setOn(Prefs.hotspotFloating(c));
        if (hotspotEditBtn != null) {
            hotspotEditBtn.setVisibility(s.ssidConfirmed && s.credentialsConfirmed ? View.GONE : View.VISIBLE);
        }
        if (Hotspot.CONFIG_ACTION.state == Tweaks.Action.BUSY) {
            hotspotInfoDesc.setText(L.t("Saving..."));
            hotspotInfoDesc.setTextColor(Kit.AMBER);
        } else if (Hotspot.CONFIG_ACTION.state == Tweaks.Action.FAILED) {
            hotspotInfoDesc.setText(Hotspot.CONFIG_ACTION.detail);
            hotspotInfoDesc.setTextColor(Kit.AMBER);
        } else if (!s.ssid.isEmpty()) {
            // Do not expose plaintext passphrase on the primary card; mark unconfirmed local drafts explicitly
            String info = s.open ? s.ssid + " · " + L.t("Open network")
                    : s.password.isEmpty() ? s.ssid + " · " + L.t("Password not set")
                    : s.ssid + " · WPA";
            if (s.ssidConfirmed && s.credentialsConfirmed) {
                info += " · " + L.t("The car sets the hotspot name and password, so they can't be changed here.");
            } else if (!s.credentialsConfirmed && (s.open || !s.password.isEmpty())) {
                info += " · " + L.t("Saved locally");
            }
            hotspotInfoDesc.setText(info);
            hotspotInfoDesc.setTextColor(Kit.MUTED);
        } else {
            hotspotInfoDesc.setText(L.t("Tap Edit to set hotspot name and password for QR code."));
            hotspotInfoDesc.setTextColor(Kit.MUTED);
        }
    }

    private void refreshTelemetryFloat() {
        boolean on = Prefs.telemetryFloating(c);
        boolean permitted = TelemetryOverlay.canDrawOverlay(c);
        int displayMode = Prefs.telemetryDisplayMode(c);
        boolean launcherOnly = displayMode == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY;
        boolean canDetectLauncher = TelemetryOverlay.canDetectLauncher(c);

        telemetrySwitch.setOn(on);
        if (!on) {
            telemetryState.setText(L.t("Off"));
            telemetryState.setTextColor(Kit.MUTED);
        } else if (!permitted) {
            telemetryState.setText(L.t("Needs overlay permission"));
            telemetryState.setTextColor(Kit.AMBER);
        } else if (launcherOnly && !canDetectLauncher) {
            telemetryState.setText(L.t("Needs usage access"));
            telemetryState.setTextColor(Kit.AMBER);
        } else if (!RecorderService.live.running) {
            telemetryState.setText(L.t("Service stopped"));
            telemetryState.setTextColor(Kit.AMBER);
        } else if (Hotspot.isGearUnsafeForOverlay(c) || BlindSpot.isSuppressingOverlays()
                || Hotspot.isOemTurnCameraActive()) {
            telemetryState.setText(L.t("Hidden for camera safety"));
            telemetryState.setTextColor(Kit.AMBER);
        } else if (launcherOnly) {
            if (!Prefs.linkEnabled(c)) {
                telemetryState.setText(L.t("Active on Launcher — camera auto-hide needs Vehicle data link"));
                telemetryState.setTextColor(Kit.AMBER);
            } else if (TelemetryOverlay.isShowing()) {
                telemetryState.setText(Hotspot.isGearSensorLive()
                        ? L.t("Showing on Launcher")
                        : L.t("Showing on Launcher — waiting for gear/camera link"));
                telemetryState.setTextColor(Kit.ACCENT);
            } else {
                telemetryState.setText(Hotspot.isGearSensorLive()
                        ? L.t("Active — shown on Launcher only")
                        : L.t("Active on Launcher — waiting for gear/camera link"));
                telemetryState.setTextColor(Kit.ACCENT);
            }
        } else if (!Prefs.linkEnabled(c)) {
            if (TelemetryOverlay.isShowing()) {
                telemetryState.setText(L.t("Showing now — camera auto-hide needs Vehicle data link"));
            } else if (Prefs.telemetryAutoHideInApp(c)) {
                telemetryState.setText(L.t("Active over other apps — camera auto-hide needs Vehicle data link"));
            } else {
                telemetryState.setText(L.t("Ready — camera auto-hide needs Vehicle data link"));
            }
            telemetryState.setTextColor(Kit.AMBER);
        } else if (TelemetryOverlay.isShowing()) {
            telemetryState.setText(Hotspot.isGearSensorLive()
                    ? L.t("Showing now")
                    : L.t("Showing now — waiting for gear/camera link"));
            telemetryState.setTextColor(Kit.ACCENT);
        } else if (Prefs.telemetryAutoHideInApp(c)) {
            telemetryState.setText(Hotspot.isGearSensorLive()
                    ? L.t("Active — shown over other apps")
                    : L.t("Active over other apps — waiting for gear/camera link"));
            telemetryState.setTextColor(Kit.ACCENT);
        } else {
            telemetryState.setText(Hotspot.isGearSensorLive()
                    ? L.t("Ready")
                    : L.t("Ready — waiting for gear/camera link"));
            telemetryState.setTextColor(Kit.ACCENT);
        }

        telemetryAllowRow.setVisible(on && !permitted);
        TextView allowPill = (TextView) telemetryAllowRow.control;
        allowPill.setText(TelemetryOverlay.PERM_ACTION.state == Tweaks.Action.BUSY ? L.t("Allowing...")
                : TelemetryOverlay.PERM_ACTION.state == Tweaks.Action.OK ? L.t("Allowed") : L.t("Allow"));
        telemetryAllowRow.setDesc(TelemetryOverlay.PERM_ACTION.state == Tweaks.Action.FAILED
                ? TelemetryOverlay.PERM_ACTION.detail
                : L.t("Allow drawing over other apps so the floating telemetry window can appear."));

        telemetryUsageRow.setVisible(on && launcherOnly && !canDetectLauncher);
        TextView usagePill = (TextView) telemetryUsageRow.control;
        usagePill.setText(TelemetryOverlay.USAGE_PERM_ACTION.state == Tweaks.Action.BUSY ? L.t("Allowing...")
                : TelemetryOverlay.USAGE_PERM_ACTION.state == Tweaks.Action.FAILED ? L.t("Open settings")
                : L.t("Allow"));
        telemetryUsageRow.setDesc(TelemetryOverlay.USAGE_PERM_ACTION.state == Tweaks.Action.FAILED
                ? L.t("Open Usage access settings and turn on EV TripLog to detect the Launcher.")
                : L.t("Allow usage access so the window shows only on the Launcher and hides over other apps."));

        int activeModeChip = !on ? 2 : (launcherOnly ? 0 : 1);
        for (int i = 0; i < telemetryModeChips.length; i++) {
            boolean sel = i == activeModeChip;
            telemetryModeChips[i].setTextColor(sel ? Kit.ON_ACCENT : Kit.SOFT);
            telemetryModeChips[i].setBackground(sel
                    ? Ui.round(Kit.ACCENT, 16 * k.scale, c)
                    : Ui.stroke(Kit.LINE, Kit.NEUTRAL_BG, 16 * k.scale, c));
        }
        telemetryModeDesc.setText(!on ? L.t("Floating telemetry is hidden.")
                : launcherOnly ? L.t("Shows only on the car's Launcher (Home screen) and hides automatically over other apps.")
                : Prefs.telemetryAutoHideInApp(c) ? L.t("Shows over other apps (hidden inside EV TripLog).")
                : L.t("Shows over all apps on screen."));

        java.util.List<TelemetryOverlayModel.Metric> selected = Prefs.telemetryMetrics(c);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < selected.size(); i++) {
            if (i > 0) sb.append(" · ");
            sb.append(TelemetryOverlay.metricLabel(selected.get(i)));
        }
        telemetryMetricsRow.setDesc(sb.toString());
        TelemetryOverlayModel.ColorPreset cp = Prefs.telemetryPalette(c);
        TelemetryOverlayModel.AccentPreset ap = Prefs.telemetryAccent(c);
        telemetryColorRow.setDesc(ap == TelemetryOverlayModel.AccentPreset.AUTO
                ? TelemetryOverlay.paletteName(cp)
                : TelemetryOverlay.paletteName(cp) + " · " + TelemetryOverlay.accentName(ap));
        telemetryStyleRow.setDesc(TelemetryOverlay.layoutName(Prefs.telemetryLayout(c))
                + " · " + L.t("Size") + " " + Prefs.telemetrySizePct(c) + "%"
                + " · " + L.t("Opacity") + " " + Prefs.telemetryOpacity(c) + "%");
        telemetryAutoHideRow.setVisible(!launcherOnly);
        telemetryAutoHideSwitch.setOn(Prefs.telemetryAutoHideInApp(c));
    }

    private void refresh() {
        refreshTelemetryFloat();
        refreshHotspot();
        int roam = shownRoaming();
        boolean on = roam == 1;
        roamSwitch.setOn(on);
        if (Tweaks.ROAMING.state == Tweaks.Action.FAILED) {
            roamState.setText(Tweaks.ROAMING.detail);
            roamState.setTextColor(Kit.AMBER);
        } else {
            roamState.setText(roam == 1 ? L.t("On") : roam == 0 ? L.t("Off") : L.t("Unknown"));
            roamState.setTextColor(on ? Kit.ACCENT : Kit.MUTED);
        }
        keepRoamSwitch.setOn(Prefs.keepRoaming(c));
        keepAvasSwitch.setOn(Prefs.keepAvasOff(c));
        autoModemSwitch.setOn(Prefs.autoModemReboot(c));
        refreshBlindSpot();
        cloud.update(Tweaks.CLOUD);
        avas.update(Tweaks.AVAS);
        modem.update(Tweaks.MODEM);

        NetStatus.Snapshot n = NetStatus.read(c);
        if (!n.available) {
            connCell.setText(L.t("Network status unavailable"));
            connCellNote.setText("");
            setDot(dotCell, Kit.DOT_OFF);
            connBadge.setVisibility(View.GONE);
        } else {
            connCell.setText(n.cellular ? L.t("Connected") : L.t("Not connected"));
            connCellNote.setText(!n.cellular ? "" : n.validated ? L.t("Internet works") : L.t("No internet yet"));
            connCellNote.setVisibility(n.cellular ? View.VISIBLE : View.GONE);
            setDot(dotCell, !n.cellular ? Kit.DOT_OFF : n.validated ? Kit.ACCENT : Kit.AMBER);
            connBadge.setVisibility(n.cellular && n.roamingNow ? View.VISIBLE : View.GONE);
        }
        showModem(Tweaks.net());
        connApps.setText(n.appsUse == NetStatus.APPS_WIFI ? L.t("Wi-Fi")
                : n.appsUse == NetStatus.APPS_CELLULAR ? L.t("Cellular")
                : n.appsUse == NetStatus.APPS_ETHERNET ? L.t("Ethernet")
                : n.appsUse == NetStatus.APPS_OTHER ? L.t("Other") : L.t("Nothing"));
    }

    private void refreshBlindSpot() {
        boolean on = Prefs.blindSpot(c);
        blindSwitch.setOn(on);
        boolean permitted = BlindSpot.permitted(c);
        int st = BlindSpot.state();
        String say = !on ? L.t("Off")
                : !permitted ? L.t("Needs permission")
                : st == BlindSpot.NEEDS_LINK ? L.t("Needs the Vehicle data link")
                : st == BlindSpot.SHOWING ? L.t("Showing now") : L.t("Ready");
        blindState.setText(say);
        blindState.setTextColor(on && permitted && st >= BlindSpot.READY ? Kit.ACCENT : on ? Kit.AMBER : Kit.MUTED);
        blindAllowRow.setVisible(on && !permitted);
        TextView pill = (TextView) blindAllowRow.control;
        pill.setText(Tweaks.BLIND_SPOT.state == Tweaks.Action.BUSY ? L.t("Allowing...")
                : Tweaks.BLIND_SPOT.state == Tweaks.Action.OK ? L.t("Allowed") : L.t("Allow"));
        blindAllowRow.setDesc(Tweaks.BLIND_SPOT.state == Tweaks.Action.FAILED ? Tweaks.BLIND_SPOT.detail
                : L.t("The camera, and drawing over other apps, are given through the car's network debugging."));
        int view = Prefs.blindSpotView(c);
        if (view != shownView) {
            shownView = view;
            blindViews.removeAllViews();
            blindViews.addView(chip(L.t("Side view"), view == SideCamera.VIEW_SIDE, pickView(SideCamera.VIEW_SIDE)));
            blindViews.addView(chip(L.t("Fisheye"), view == SideCamera.VIEW_FISHEYE, pickView(SideCamera.VIEW_FISHEYE)));
        }
        int want = on ? 1 : 0;
        if (want != blindOptionsShown) {
            if (blindOptionsShown >= 0) android.transition.TransitionManager.beginDelayedTransition(blindCard);
            blindOptionsShown = want;
            blindOptions.setVisibility(on ? View.VISIBLE : View.GONE);
        }
        blindParkSwitch.setOn(Prefs.blindSpotFisheyeInPark(c));
        blindClusterSwitch.setOn(Prefs.blindSpotCluster(c));
        boolean limit = Prefs.blindSpotSpeedLimit(c);
        blindSpeedSwitch.setOn(limit);
        blindSpeedBox.setVisibility(limit ? View.VISIBLE : View.GONE);
        int[] range = Prefs.blindSpotSpeedRange(c);
        blindSpeedSlider.setRange(range[0], range[1]);
        blindSpeedValue.setText(speedRangeText(range[0], range[1]));
    }

    /** The radio and the two mobile connections, from the helper's latest reading (nothing without the link). */
    private void showModem(Tweaks.Net m) {
        boolean fresh = m != null && Prefs.linkEnabled(c) && System.currentTimeMillis() - m.atMs < 120_000;
        if (!fresh) {
            connNet.setText("-");
            connApn2.setText("-");
            connApn3.setText("-");
            connRaw.setText(L.t("Needs the Vehicle data link"));
            setDot(dotNet, Kit.DOT_OFF);
            setDot(dotApn, Kit.DOT_OFF);
            return;
        }
        int gen = Tweaks.generation(m.type);
        boolean simOk = m.sim.equals("LOADED") || m.sim.equals("READY");
        String type = gen == 4 ? "LTE" : gen == 5 ? "5G" : gen == 3 ? "3G" : gen == 2 ? "2G" : "";
        if (gen == 0) {
            connNet.setText(simOk || m.sim.isEmpty() ? L.t("No signal") : L.t("SIM not ready"));
        } else {
            connNet.setText(gen >= 4 ? type : type + " (" + m.type + ")");
        }
        setDot(dotNet, gen >= 4 ? Kit.ACCENT : Kit.AMBER);
        int d2 = Tweaks.apnDown(m.apn2Real, m.apn2State);
        int d3 = Tweaks.apnDown(m.apn3Real, m.apn3State);
        connApn2.setText(d2 < 0 ? "-" : d2 == 1 ? L.t("Disconnected") : L.t("Connected"));
        connApn3.setText(d3 < 0 ? "-" : d3 == 1 ? L.t("Disconnected") : L.t("Connected"));
        setDot(dotApn, d2 < 0 || d3 < 0 ? Kit.DOT_OFF : d2 == 0 && d3 == 0 ? Kit.ACCENT : Kit.AMBER);
        connRaw.setText(m.lines());
    }

    // ---- a card with one button that shows what is going on -----------------------------------------------
    /** A card with a title, a description, a result line and one button that shows what is going on. */
    private final class ActionView {
        final LinearLayout card = k.card();
        final LinearLayout button = k.row();
        private final TextView buttonText;
        private final Kit.IconView check;
        private final TextView detail;
        private final String idle;
        private final String busy;
        private final String done;

        ActionView(String title, String desc, String idle, String busy, String done) {
            this.idle = idle;
            this.busy = busy;
            this.done = done;
            LinearLayout top = k.row();
            top.setPadding(k.d(16), k.d(10), k.d(16), k.d(10));
            LinearLayout text = k.column();
            text.addView(k.label(title, 16, Kit.TEXT, Kit.BOLD));
            TextView dd = k.label(desc, 12.5f, Kit.MUTED, Kit.MEDIUM);
            dd.setPadding(0, k.d(3), 0, 0);
            text.addView(dd);
            detail = k.label("", 12.5f, Kit.MUTED, Kit.BOLD);
            detail.setPadding(0, k.d(4), 0, 0);
            detail.setVisibility(View.GONE);
            text.addView(detail);
            top.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));

            button.setGravity(Gravity.CENTER);
            button.setPadding(k.d(16), 0, k.d(16), 0);
            check = new Kit.IconView(c, Kit.IconView.CHECK, Kit.ACCENT);
            LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(k.d(16), k.d(16));
            ilp.setMarginEnd(k.d(6));
            button.addView(check, ilp);
            buttonText = k.label(idle, 14, Kit.ON_ACCENT, Kit.BOLD);
            button.addView(buttonText);
            LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(-2, k.d(44));
            blp.setMarginStart(k.d(12));
            top.addView(button, blp);
            button.setMinimumWidth(k.d(108));
            card.addView(top, new LinearLayout.LayoutParams(-1, -2));
            apply(Tweaks.Action.IDLE);
        }

        void update(Tweaks.Action a) {
            apply(a.state);
            String d = a.detail;
            detail.setVisibility(d.isEmpty() ? View.GONE : View.VISIBLE);
            detail.setText(d);
            detail.setTextColor(a.state == Tweaks.Action.FAILED ? Kit.AMBER : Kit.MUTED);
        }

        private void apply(int state) {
            int bg = state == Tweaks.Action.BUSY ? Kit.BUSY_BG
                    : state == Tweaks.Action.OK ? Kit.ACCENT_SOFT : Kit.ACCENT;
            int fg = state == Tweaks.Action.BUSY ? Kit.OFF_THUMB
                    : state == Tweaks.Action.OK ? Kit.ACCENT : Kit.ON_ACCENT;
            button.setBackground(Ui.round(bg, 22 * k.scale, c));
            buttonText.setTextColor(fg);
            buttonText.setText(state == Tweaks.Action.BUSY ? busy : state == Tweaks.Action.OK ? done : idle);
            check.setVisibility(state == Tweaks.Action.OK ? View.VISIBLE : View.GONE);
            button.setEnabled(state != Tweaks.Action.BUSY);
        }
    }
}
