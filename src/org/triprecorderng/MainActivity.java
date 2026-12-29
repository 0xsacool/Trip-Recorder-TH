package org.triprecorderng;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Main screen laid out like the stock "Driving behavior" app (shown as EV TripLog): a title bar with Q&A and Setting
 * buttons, a left tab menu (This Trip, My Trips, Attainment, Statistics) and a content area.
 */
public class MainActivity extends Activity {
    private static final int TAB_THIS = 0;
    private static final int TAB_TRIPS = 1;
    private static final int TAB_ATTAIN = 2;
    private static final int TAB_STATS = 3;
    private static final int TAB_CHARGE = 4;
    private static final int TAB_TWEAKS = 5;
    private static String appTitle() {
        return "EV TripLog"; // the name is not translated
    }

    private final Handler ui = new Handler(Looper.getMainLooper());
    private List<Trip> trips = new ArrayList<>();
    private List<Charge> charges = new ArrayList<>();

    private FrameLayout content;
    private NavigationStrip navView;
    private final NavigationPage[] pages = new NavigationPage[6];
    private android.animation.ValueAnimator navigationAnimator;
    private final SharedMotionController.NavigationBudget navigationBudget = new SharedMotionController.NavigationBudget();
    private String navigationTheme;
    private LinearLayout menuToggle;
    private MenuPanelIcon menuPanelIcon;
    private final DashboardMenu dashboardMenu = new DashboardMenu();
    private final DashboardMenu headerMenu = new DashboardMenu();
    private LinearLayout appBar;
    private TextView restoreHeader;
    private int headerMode;
    private boolean headerCollapsed;
    private LinearLayout shellBody;
    private boolean bottomNav;
    private boolean xtremeNav;
    private LinearLayout telemetryButton;
    private int telemetryButtonState = -1;
    private View qaButton;
    private View settingButton;
    // title bar actions of the detail screens
    private LinearLayout exportButton;
    private LinearLayout placeButton;
    private LinearLayout deleteButton;
    private TextView titleView;
    private final LinearLayout[] tabViews = new LinearLayout[6];
    private final android.graphics.Typeface[] tabTypefaces = new android.graphics.Typeface[6];
    private final int[] tabGravities = new int[6];
    private final int[] tabIcons = new int[6];
    private int tab = TAB_THIS;
    private String overlay = null; // "detail", "settings", "qa" or null
    private volatile boolean updateBusy;
    private boolean checkingUpdates, interactiveUpdateCheck;
    private long lastUpdateCheck;
    private String checkedChannel;
    private Updates.Check cachedUpdate;
    private TextView updateButton;
    private TextView updatesValue, channelValue;

    // live widgets of the currently shown page
    private Runnable pageRefresh;
    private TweaksPage.Host.BackHandler pageBack;
    private boolean resumed;
    private boolean appearanceLight,appearanceRecreating;
    private int statsMetric = Stats.MILEAGE;
    private boolean statsMonthly = false;
    private long lastLoad;
    // scroll position of the My Trips list, kept across the periodic refresh and the detail screen
    private ListView tripsList;
    private ListView chargeList;
    private int tripsFirst;
    private int tripsTop;

    // ---- lifecycle -------------------------------------------------------------------------
    @Override protected void onCreate(Bundle b) {
        appearanceLight=Prefs.lightAppearance(this);
        Ui.setAppearance(appearanceLight);
        setTheme(appearanceLight?android.R.style.Theme_Material_Light_NoActionBar:android.R.style.Theme_DeviceDefault_NoActionBar);
        super.onCreate(b);
        Diag.init(this);
        buildShell();
        if(b==null){handleExtras(getIntent(),false);requestPerms(false);}
        startRecorder();
        int restored=b==null?tab:b.getInt("appearance_tab",TAB_THIS);
        select(Math.max(TAB_THIS,Math.min(TAB_TWEAKS,restored)));
        if(b!=null){
            String page=b.getString("appearance_overlay");
            if("settings".equals(page)||"qa".equals(page))showOverlay(page);
        }
    }

    @Override protected void onSaveInstanceState(Bundle out){
        out.putInt("appearance_tab",tab);
        out.putString("appearance_overlay",overlay);
        super.onSaveInstanceState(out);
    }

    private void refreshAppearance(boolean force){
        // Do not interrupt an open trip or charge detail on a system mode change.
        if(!force&&"detail".equals(overlay))return;
        if(!appearanceRecreating&&(force||Prefs.lightAppearance(this)!=appearanceLight)){
            appearanceRecreating=true;
            Hotspot.syncOverlay();
            TelemetryOverlay.sync(this);
            recreate();
        }
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration config){
        super.onConfigurationChanged(config);
        settleNavigation();
        refreshAppearance(false);
        TelemetryOverlay.sync(this);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleExtras(intent, true);
    }

    /**
     * Test hooks: "adb shell am start ... --ez demo_trips true" adds sample trips, clear_demo removes them;
     * "--es blind_test left|right --ei blind_secs 20" shows the blind-spot window as if that signal were on, and
     * "--ed blind_speed 30" makes its speed range judge as if the car went that fast, for as long.
     */
    private void handleExtras(final Intent i, boolean live) {
        if (i == null) return;
        String openTab = i.getStringExtra("open_tab");
        if ("tweaks".equals(openTab)) {
            if (live) {
                // Call select() directly so the previous tab's scroll position is saved cleanly
                select(TAB_TWEAKS);
            } else {
                overlay = null;
                tab = TAB_TWEAKS;
            }
        }
        String blind = i.getStringExtra("blind_test");
        if (blind != null) BlindSpot.test("left".equals(blind) ? SideCamera.LEFT : SideCamera.RIGHT, i.getIntExtra("blind_secs", 20));
        double blindSpeed = i.getDoubleExtra("blind_speed", Double.NaN);
        if (!Double.isNaN(blindSpeed)) BlindSpot.testSpeed(blindSpeed, i.getIntExtra("blind_secs", 20));
        final boolean add = i.getBooleanExtra("demo_trips", false);
        final boolean clear = i.getBooleanExtra("clear_demo", false);
        if (!add && !clear) return;
        new Thread(new Runnable() {
            @Override public void run() {
                if (clear) DemoData.clear(MainActivity.this);
                if (add) {
                    DemoData.insert(MainActivity.this);
                    DemoData.insertCharges(MainActivity.this);
                }
                ui.post(new Runnable() {
                    @Override public void run() {
                        loadTrips(null);
                    }
                });
            }
        }).start();
    }

    @Override protected void onResume() {
        super.onResume();
        refreshAppearance(false);
        if(appearanceRecreating)return;
        resumed = true;
        TelemetryOverlay.setAppForeground(this, true);
        refreshTelemetryButton();
        updateDashboardVisibility();
        refreshDashboardMenu(true);
        ui.post(ticker);
        ui.postDelayed(linkCheck, 1500);
        ui.postDelayed(autoUpdateCheck, 3000);
        ui.postDelayed(autoStartReminder, 4500);
    }

    @Override protected void onPause() {
        super.onPause();
        resumed = false;
        TelemetryOverlay.setAppForeground(this, false);
        settleNavigation();
        appBar.animate().cancel();
        appBar.setAlpha(1);
        appBar.setTranslationY(0);
        appBar.setVisibility(headerCollapsed ? View.GONE : View.VISIBLE);
        updateDashboardVisibility();
        ui.removeCallbacks(autoHideMenu);
        ui.removeCallbacks(ticker);
        ui.removeCallbacks(linkCheck);
        ui.removeCallbacks(autoUpdateCheck);
        ui.removeCallbacks(autoStartReminder);
    }

    // Once per installed APK, remind the user without opening or changing system settings while driving.
    private final Runnable autoStartReminder = () -> {
        if (resumed && hasWindowFocus() && !AutoStartRepair.busy && !AutoStartRepair.moving()
                && Prefs.takeAutoStartRepairReminder(this))
            toast(L.t("After updating, use BYD auto-start apps in Settings to restore automatic start."));
    };

    // A passive foreground-only check, never a download, install or automatic dialog.
    private final Runnable autoUpdateCheck = () -> {
        long now = android.os.SystemClock.elapsedRealtime();
        if (lastUpdateCheck == 0 || now - lastUpdateCheck >= 30 * 60 * 1000L
                || !Updates.channel(this).equals(checkedChannel)) {
            checkForUpdates(false);
        }
    };

    private AlertDialog linkDialog;

    private final Runnable linkCheck = new Runnable() {
        @Override public void run() {
            maybeAskLink();
        }
    };

    /**
     * Asks whether to turn on the Vehicle data link, so that nobody has to find the switch: the first time the app is
     * opened after an install or an update with it off, and again after a week if it is still off, never at every
     * opening. It is the same explanation and consent as the switch in Setting, and it does not look at the speed.
     * Skipped for anyone who has already decided in Setting. Returns whether a question is on screen.
     */
    private boolean maybeAskLink() {
        if (isFinishing() || isDestroyed()) return false;
        if (linkDialog != null && linkDialog.isShowing()) return true;
        if (Prefs.linkEnabled(this) || Prefs.linkConsented(this) || !Prefs.linkQuestionDue(this)) return false;
        Intent in = getIntent();
        if (in != null && in.getBooleanExtra("skip_alert", false)) return false;
        Prefs.setLinkAsked(this);
        Diag.log("asking whether to turn on the vehicle data link");
        try {
            linkDialog = confirmEnableLink(true);
        } catch (Throwable t) {
            Diag.log("could not show the data link question", t);
            linkDialog = null;
        }
        return linkDialog != null;
    }

    // BYD does not expose the switch state. The non-blocking status is shown in Settings instead
    // of interrupting a drive with a modal based on an unconfirmed inference.

    private final Runnable ticker = new Runnable() {
        @Override public void run() {
            long now = System.currentTimeMillis();
            if (now - lastLoad > 8000) loadTrips(null);
            if (pageRefresh != null) pageRefresh.run();
            refreshTelemetryButton();
            ui.postDelayed(this, DashboardRefresh.uiMs(Prefs.performanceRefresh(MainActivity.this),
                    resumed && overlay == null && tab == TAB_THIS));
        }
    };

    private void updateDashboardVisibility() {
        RecorderService.dashboardVisible = resumed && overlay == null && tab == TAB_THIS;
    }

    private final Runnable autoHideMenu = () -> {
        if (TelemetryPicker.isOpen() || !hasWindowFocus()) { restartMenuTimer(); return; }
        if (headerMenu.schedule(resumed,tab==TAB_THIS,overlay!=null)) {
            headerMenu.hideAutomatically();
            applyHeader(true);
        }
        if (dashboardMenu.schedule(resumed, tab == TAB_THIS, overlay != null)) {
            dashboardMenu.hideAutomatically();
            applyDashboardMenu();
        }
    };

    private void restartMenuTimer() {
        ui.removeCallbacks(autoHideMenu);
        if (dashboardMenu.schedule(resumed, tab == TAB_THIS, overlay != null) ||
                headerMenu.schedule(resumed,tab==TAB_THIS,overlay!=null))
            ui.postDelayed(autoHideMenu, DashboardMenu.AUTO_HIDE_MS);
    }

    private void refreshDashboardMenu(boolean entering) {
        dashboardMenu.configure(Prefs.dashboardMenuMode(this));
        headerMode=Prefs.dashboardHeaderMode(this);
        headerMenu.configure(headerMode==2 ? DashboardMenu.AUTO : DashboardMenu.ALWAYS);
        if(entering) headerMenu.enterDashboard();
        applyHeader(false);
        if (entering && tab == TAB_THIS && overlay == null) dashboardMenu.enterDashboard();
        applyDashboardMenu();
        restartMenuTimer();
    }

    private void applyDashboardMenu() {
        if (navView == null || menuToggle == null || content == null) return;
        boolean dashboard = tab == TAB_THIS, fullScreen = overlay != null;
        boolean visible = dashboardMenu.showNavigation(dashboard, fullScreen);
        if (!visible && navigationAnimator != null) settleNavigation();
        navView.setVisibility(visible ? View.VISIBLE : View.GONE);
        menuToggle.setVisibility(dashboardMenu.showToggle(dashboard, fullScreen) ? View.VISIBLE : View.GONE);
        // Match the other title-bar actions; no accent-colored button or extra visual chrome.
        String action = L.t(DashboardMenu.toggleLabel(visible));
        menuPanelIcon.setState(bottomNav,visible);
        menuToggle.setContentDescription(action);
        LinearLayout.LayoutParams margins = (LinearLayout.LayoutParams) content.getLayoutParams();
        int left = fullScreen ? Ui.dp(this, 24) : bottomNav ? Ui.dp(this, xtremeNav ? 4 : 12)
                : visible ? 0 : Ui.dp(this, 24);
        if (margins.leftMargin != left) {
            margins.leftMargin = left;
            content.requestLayout();
        }
    }

    private void applyHeader(boolean allowMotion) {
        if(appBar==null || restoreHeader==null) return;
        boolean dashboard=tab==TAB_THIS && overlay==null;
        boolean compact=dashboard && headerMode==1;
        boolean collapse=dashboard && !headerMenu.showNavigation(true,false);
        appBar.setPadding(Ui.dp(this,24),Ui.dp(this,compact ? 0 : 14),Ui.dp(this,24),0);
        android.view.ViewGroup.LayoutParams params=appBar.getLayoutParams();
        int height=Ui.dp(this,compact ? 48 : 64);
        if(params.height!=height){params.height=height;appBar.setLayoutParams(params);}
        titleView.setTextSize(compact ? 21 : 26);
        if (telemetryButton != null) ((LinearLayout) telemetryButton).getChildAt(1).setVisibility(compact ? View.GONE : View.VISIBLE);
        ((LinearLayout)qaButton).getChildAt(1).setVisibility(compact ? View.GONE : View.VISIBLE);
        ((LinearLayout)settingButton).getChildAt(1).setVisibility(compact ? View.GONE : View.VISIBLE);
        restoreHeader.setVisibility(collapse ? View.VISIBLE : View.GONE);
        if(headerCollapsed==collapse && allowMotion) return;
        headerCollapsed=collapse;
        appBar.animate().cancel();
        boolean animate=allowMotion && dashboard && android.animation.ValueAnimator.areAnimatorsEnabled() &&
                Prefs.motionMode(this)!=SharedMotionController.Mode.OFF;
        appBar.setVisibility(View.VISIBLE);
        if(!animate){
            appBar.setAlpha(1);appBar.setTranslationY(0);
            appBar.setVisibility(collapse ? View.GONE : View.VISIBLE);
        } else {
            appBar.animate().alpha(collapse ? 0 : 1).translationY(collapse ? -Ui.dp(this,8) : 0)
                .setDuration(120).withEndAction(()->{if(headerCollapsed) appBar.setVisibility(View.GONE);}).start();
        }
    }

    @Override public boolean dispatchTouchEvent(android.view.MotionEvent ev) {
        // Count every ordinary interaction as activity, without intercepting touches or changing the trip recorder.
        if (ev.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                || ev.getActionMasked() == android.view.MotionEvent.ACTION_UP)
            restartMenuTimer();
        return super.dispatchTouchEvent(ev);
    }

    @Override public void onBackPressed() {
        settleNavigation();
        if (overlay != null) {
            closeOverlay();
            return;
        }
        if (pageBack != null && pageBack.onBack()) return;
        super.onBackPressed();
    }

    private void loadTrips(final Runnable then) {
        lastLoad = System.currentTimeMillis();
        new Thread(new Runnable() {
            @Override public void run() {
                List<Trip> loaded = TripDb.get(MainActivity.this).all();
                boolean unsplit = false;
                for (Trip t : loaded) if (t.ended && Double.isNaN(t.driveSec)) unsplit = true;
                // older and restored trips get their driving/parked split worked out from their stored samples
                if (unsplit && DriveSplit.backfill(MainActivity.this) > 0) loaded = TripDb.get(MainActivity.this).all();
                final List<Trip> all = loaded;
                final List<Charge> allCharges = TripDb.get(MainActivity.this).charges();
                ui.post(new Runnable() {
                    @Override public void run() {
                        trips = all;
                        charges = allCharges;
                        for (int i = TAB_TRIPS; i <= TAB_CHARGE; i++) {
                            if (pages[i] != null) pages[i].dirty = true;
                        }
                        if (then != null) then.run();
                        else if (overlay == null && (tab == TAB_TRIPS || tab == TAB_ATTAIN
                                || tab == TAB_STATS || tab == TAB_CHARGE)) renderCurrentTab();
                    }
                });
            }
        }).start();
    }

    // ---- shell: top bar, tab menu, content -------------------------------------------------
    private void buildShell() {
        int p24 = Ui.dp(this, 24);

        FrameLayout root = new FrameLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_LTR); // title bar and menu stay where the driver reaches them
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Ui.BG_CENTER, Ui.BG, Ui.BG});
        bg.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        bg.setGradientRadius(Ui.dp(this, 900));
        bg.setGradientCenter(0.7f, 0.35f);
        root.setBackground(bg);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, new FrameLayout.LayoutParams(-1, -1));

        // title bar
        LinearLayout bar = new LinearLayout(this);
        appBar=bar;
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(p24, Ui.dp(this, 14), p24, 0);
        GlyphView back = new GlyphView(this, GlyphView.BACK);
        back.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                onBackPressed();
            }
        });
        bar.addView(back, new LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)));
        titleView = Ui.text(this, appTitle(), 26, Ui.TEXT_VALUE);
        titleView.setPadding(Ui.dp(this, 12), 0, 0, 0);
        titleView.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START); // the title bar stays left to right
        bar.addView(titleView, new LinearLayout.LayoutParams(0, -2, 1f));
        menuToggle = new LinearLayout(this);
        menuToggle.setOrientation(LinearLayout.HORIZONTAL);
        menuToggle.setGravity(Gravity.CENTER);
        menuToggle.setPadding(0, 0, 0, 0);
        menuPanelIcon = new MenuPanelIcon(this);
        menuToggle.addView(menuPanelIcon,new LinearLayout.LayoutParams(Ui.dp(this,26),Ui.dp(this,26)));
        menuPanelIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        menuToggle.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        android.util.TypedValue ripple = new android.util.TypedValue();
        if (getTheme().resolveAttribute(android.R.attr.selectableItemBackground,ripple,true))
            menuToggle.setBackgroundResource(ripple.resourceId);
        menuToggle.setFocusable(true);
        menuToggle.setVisibility(View.GONE);
        menuToggle.setOnClickListener(v -> {
            dashboardMenu.toggle();
            applyDashboardMenu();
            restartMenuTimer();
        });
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        toggleParams.setMargins(Ui.dp(this, 8), 0, Ui.dp(this, 4), 0);
        bar.addView(menuToggle, toggleParams);
        telemetryButton = barButton(GlyphView.OVERLAY, L.t("Float"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                toggleFloatingTelemetry();
            }
        });
        telemetryButton.setOnLongClickListener(new View.OnLongClickListener() {
            @Override public boolean onLongClick(View v) {
                select(TAB_TWEAKS);
                return true;
            }
        });
        bar.addView(telemetryButton);
        qaButton = barButton(GlyphView.HELP, L.t("Driving Behavior Q&A"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                showOverlay("qa");
            }
        });
        bar.addView(qaButton);
        updateButton = Ui.text(this, L.t("Update"), 18, 0xFF111820);
        updateButton.setGravity(Gravity.CENTER);
        updateButton.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        GradientDrawable updateBg = new GradientDrawable();
        updateBg.setColor(0xFF43D9EC);
        updateBg.setCornerRadius(Ui.dp(this, 8));
        updateButton.setBackground(updateBg);
        updateButton.setVisibility(View.GONE);
        updateButton.setOnClickListener(v -> {
            if (!updateBusy && hasNewerUpdate()) showUpdateResult(checkedChannel, cachedUpdate);
            else checkForUpdates();
        });
        bar.addView(updateButton, new LinearLayout.LayoutParams(-2, Ui.dp(this, 40)));
        settingButton = barButton(GlyphView.GEAR, L.t("Setting"), new View.OnClickListener() {
            @Override public void onClick(View v) {
                showOverlay("settings");
            }
        });
        bar.addView(settingButton);
        exportButton = barButton(GlyphView.SHARE, L.t("Export GPX"), null);
        placeButton = barButton(GlyphView.PIN, L.t("Show place"), null);
        deleteButton = barButton(GlyphView.TRASH, L.t("Delete"), null);
        ((TextView) deleteButton.getChildAt(1)).setTextColor(Ui.readable(0xFFFF8D8D));
        ((GlyphView) deleteButton.getChildAt(0)).setColor(Ui.readable(0xFFFF8D8D));
        exportButton.setVisibility(View.GONE);
        placeButton.setVisibility(View.GONE);
        deleteButton.setVisibility(View.GONE);
        bar.addView(exportButton);
        bar.addView(placeButton);
        bar.addView(deleteButton);
        column.addView(bar, new LinearLayout.LayoutParams(-1, Ui.dp(this, 64)));
        restoreHeader=Ui.text(this,"⌄",22,Ui.TEXT_VALUE);
        restoreHeader.setGravity(Gravity.TOP|Gravity.CENTER_HORIZONTAL);
        restoreHeader.setContentDescription(L.TH.equals(L.current()) ? "แสดงแถบด้านบน" : "Show dashboard header");
        restoreHeader.setFocusable(true);
        restoreHeader.setVisibility(View.GONE);
        restoreHeader.setOnClickListener(v->{headerMenu.enterDashboard();applyHeader(true);restartMenuTimer();});
        root.addView(restoreHeader,new FrameLayout.LayoutParams(Ui.dp(this,72),Ui.dp(this,44),
                Gravity.TOP|Gravity.CENTER_HORIZONTAL));

        LinearLayout body = new LinearLayout(this);
        shellBody = body;
        body.setOrientation(LinearLayout.HORIZONTAL);
        column.addView(body, new LinearLayout.LayoutParams(-1, 0, 1f));

        NavigationStrip nav = new NavigationStrip(this);
        nav.setOrientation(LinearLayout.VERTICAL);
        nav.setPadding(0, Ui.dp(this, 20), 0, 0);
        body.addView(nav, new LinearLayout.LayoutParams(Ui.dp(this, 260), -1));
        navView = nav;
        tabIcons[0] = res("nav_this_trip");
        tabIcons[1] = res("nav_my_trips");
        tabIcons[2] = res("nav_attainment");
        tabIcons[3] = res("nav_statistics");
        tabIcons[4] = res("nav_charging");
        tabIcons[5] = res("nav_tweaks");
        String[] names = {L.t("This Trip"), L.t("My Trips"), L.t("Attainment"), L.t("Statistics"), L.t("Charging"), L.t("Tweaks")};
        for (int i = 0; i < names.length; i++) {
            final int idx = i;
            LinearLayout t = new LinearLayout(this);
            t.setOrientation(LinearLayout.HORIZONTAL);
            t.setGravity(Gravity.CENTER_VERTICAL);
            t.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 12), 0);
            ImageView icon = new ImageView(this);
            icon.setImageResource(tabIcons[i]);
            t.addView(icon, new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
            TextView label = Ui.text(this, names[i], 22, Ui.TEXT_VALUE);
            tabTypefaces[i] = label.getTypeface();
            tabGravities[i] = label.getGravity();
            label.setPadding(Ui.dp(this, 14), 0, 0, 0);
            t.addView(label);
            t.setOnClickListener(new View.OnClickListener() {
                @Override public void onClick(View v) {
                    if (idx != tab) select(idx);
                }
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
            lp.setMargins(Ui.dp(this, 24), Ui.dp(this, i == 0 ? 8 : 16), Ui.dp(this, 12), 0);
            nav.addView(t, lp);
            tabViews[i] = t;
        }

        content = new FrameLayout(this);
        content.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View view) {}
            @Override public void onViewDetachedFromWindow(View view) { settleNavigation(); }
        });
        content.setLayoutDirection(Ui.contentDirection()); // only the content area flips for Arabic
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, -1, 1f);
        clp.setMargins(0, Ui.dp(this, 14), p24, p24);
        body.addView(content, clp);
        updateNavigationLayout();

        setContentView(root);
    }

    /** Sport themes use a horizontal bottom navigation bar; Classic keeps its original rail.
     * Re-layout on returning from Settings so switching themes is immediate. */
    private void updateNavigationLayout() {
        boolean bottom = Prefs.sportTheme(this);
        boolean xtreme = Prefs.xtremeTheme(this);
        if ((bottom == bottomNav && xtreme == xtremeNav) || shellBody == null || content == null) return;
        bottomNav = bottom;
        xtremeNav = xtreme;
        LinearLayout nav = (LinearLayout) navView;
        shellBody.removeAllViews();
        shellBody.setOrientation(bottom ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
        nav.setOrientation(bottom ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        nav.setPadding(bottom ? Ui.dp(this, xtreme ? 4 : 12) : 0, bottom ? 0 : Ui.dp(this, 20),
                bottom ? Ui.dp(this, xtreme ? 4 : 12) : 0, 0);
        nav.setGravity(bottom ? Gravity.CENTER_VERTICAL : Gravity.TOP);
        nav.setBackgroundColor(bottom ? (appearanceLight?Kit.SHEET:0xFF141B22) : android.graphics.Color.TRANSPARENT);
        for (int i = 0; i < tabViews.length; i++) {
            LinearLayout t = tabViews[i];
            t.setOrientation(xtreme ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            t.setGravity(bottom ? Gravity.CENTER : Gravity.CENTER_VERTICAL);
            t.setPadding(Ui.dp(this, xtreme ? 12 : bottom ? 4 : 18), 0, Ui.dp(this, xtreme ? 12 : bottom ? 4 : 12), 0);
            ImageView icon = (ImageView) t.getChildAt(0);
            icon.setLayoutParams(new LinearLayout.LayoutParams(Ui.dp(this, bottom ? 22 : 30),
                    Ui.dp(this, bottom ? 22 : 30)));
            TextView label = (TextView) t.getChildAt(1);
            label.setTextSize(xtreme ? 14 : bottom ? 16 : 22);
            label.setTypeface(xtreme ? android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD_ITALIC) : tabTypefaces[i]);
            label.setGravity(xtreme ? Gravity.CENTER : tabGravities[i]);
            label.setSingleLine(bottom);
            label.setEllipsize(bottom ? android.text.TextUtils.TruncateAt.END : null);
            label.setPadding(Ui.dp(this, xtreme ? 0 : bottom ? 6 : 14), 0, 0, 0);
            label.setLayoutParams(new LinearLayout.LayoutParams(xtreme ? -1 : bottom ? 0 : -2, -2, bottom && !xtreme ? 1f : 0f));
            LinearLayout.LayoutParams lp = bottom
                    ? new LinearLayout.LayoutParams(0, -1, 1f)
                    : new LinearLayout.LayoutParams(-1, Ui.dp(this, 52));
            if (!bottom) lp.setMargins(Ui.dp(this, 24), Ui.dp(this, i == 0 ? 8 : 16), Ui.dp(this, 12), 0);
            t.setLayoutParams(lp);
        }
        int margin = Ui.dp(this, xtreme ? 4 : bottom ? 12 : 24);
        LinearLayout.LayoutParams cp = bottom
                ? new LinearLayout.LayoutParams(-1, 0, 1f)
                : new LinearLayout.LayoutParams(0, -1, 1f);
        cp.setMargins(bottom ? margin : 0, Ui.dp(this, xtreme ? 2 : 14), margin, bottom ? Ui.dp(this, 4) : margin);
        if (bottom) {
            shellBody.addView(content, cp);
            shellBody.addView(nav, new LinearLayout.LayoutParams(-1, Ui.dp(this, xtreme ? 60 : 55)));
        } else {
            shellBody.addView(nav, new LinearLayout.LayoutParams(Ui.dp(this, 260), -1));
            shellBody.addView(content, cp);
        }
    }

    /** Full-screen pages (settings, Q&A, trip details) hide the menu like the stock app does. */
    private void setChrome(boolean fullScreenPage) {
        updateDashboardVisibility();
        updateNavigationLayout();
        shellBody.setBackgroundColor(xtremeNav && !fullScreenPage && tab == TAB_THIS && !appearanceLight ? 0xFF08090A : android.graphics.Color.TRANSPARENT);
        navView.setBackgroundColor(bottomNav ? (appearanceLight?Kit.SHEET:xtremeNav ? 0xFF08090A : Prefs.grTheme(this) ? 0xFF0D0D0D : Prefs.newThemeAccent(this) != 0 ? 0xFF10151B : 0xFF141B22)
                : android.graphics.Color.TRANSPARENT);
        int vis = fullScreenPage ? View.GONE : View.VISIBLE;
        refreshDashboardMenu(true);
        if (telemetryButton != null) {
            telemetryButton.setVisibility(vis);
            refreshTelemetryButton();
        }
        qaButton.setVisibility(vis);
        settingButton.setVisibility(vis);
        refreshUpdateButton();
        exportButton.setVisibility(View.GONE);
        placeButton.setVisibility(View.GONE);
        deleteButton.setVisibility(View.GONE);
    }

    private int res(String name) {
        return getResources().getIdentifier(name, "drawable", getPackageName());
    }

    private LinearLayout barButton(int glyph, String text, View.OnClickListener l) {
        LinearLayout row = new LinearLayout(this);
        row.setContentDescription(text);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 6), 0);
        row.addView(new GlyphView(this, glyph), new LinearLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30)));
        TextView t = Ui.text(this, text, 20, Ui.TEXT_VALUE);
        t.setPadding(Ui.dp(this, 8), 0, 0, 0);
        row.addView(t);
        row.setOnClickListener(l);
        return row;
    }

    private void refreshTelemetryButton() {
        if (telemetryButton == null) return;
        boolean on = Prefs.telemetryFloating(this);
        int accent = Prefs.newThemeAccent(this);
        int activeColor = appearanceLight ? Kit.ACCENT : (accent != 0 ? accent : Kit.ACCENT);
        int fg = on ? activeColor : Ui.TEXT_VALUE;
        int state = (fg & ~1) | (on ? 1 : 0);
        if (state == telemetryButtonState) return;
        telemetryButtonState = state;
        ((GlyphView) telemetryButton.getChildAt(0)).setColor(fg);
        ((TextView) telemetryButton.getChildAt(1)).setTextColor(fg);
        telemetryButton.setPadding(Ui.dp(this, on ? 12 : 18), Ui.dp(this, 6),
                Ui.dp(this, on ? 12 : 6), Ui.dp(this, 6));
        telemetryButton.setBackground(on ? Ui.round(Kit.ACCENT_SOFT, 16, this) : null);
    }

    private void toggleFloatingTelemetry() {
        boolean next = !Prefs.telemetryFloating(this);
        if (!next) {
            Prefs.setTelemetryFloating(this, false);
            Hotspot.onTelemetryToggleChanged(this, false);
            refreshTelemetryButton();
            TelemetryOverlay.sync(this);
            toast(L.t("Floating telemetry off"));
            return;
        }
        if (!TelemetryOverlay.canDrawOverlay(this)) {
            AlertDialog.Builder b = new AlertDialog.Builder(this)
                    .setTitle(L.t("Needs overlay permission"))
                    .setMessage(L.t("Allow drawing over other apps so the floating telemetry window can appear."))
                    .setNegativeButton(L.t("Cancel"), null);
            if (Prefs.linkEnabled(this)) {
                b.setPositiveButton(L.t("Allow"), (d, w) -> {
                    Prefs.setTelemetryFloating(this, true);
                    Hotspot.onTelemetryToggleChanged(this, true);
                    refreshTelemetryButton();
                    TelemetryOverlay.allowPermissions(this);
                    toast(L.t("Allowing..."));
                });
                b.setNeutralButton(L.t("Open settings"), (d, w) -> {
                    Prefs.setTelemetryFloating(this, true);
                    Hotspot.onTelemetryToggleChanged(this, true);
                    refreshTelemetryButton();
                    openOverlayPermissionSetting();
                });
            } else {
                b.setPositiveButton(L.t("Open settings"), (d, w) -> {
                    Prefs.setTelemetryFloating(this, true);
                    Hotspot.onTelemetryToggleChanged(this, true);
                    refreshTelemetryButton();
                    openOverlayPermissionSetting();
                });
            }
            Ui.show(b);
            return;
        }
        Prefs.setTelemetryFloating(this, true);
        Hotspot.onTelemetryToggleChanged(this, true);
        refreshTelemetryButton();
        TelemetryOverlay.sync(this);
        if (Prefs.telemetryDisplayMode(this) == TelemetryOverlayModel.DISPLAY_LAUNCHER_ONLY) {
            TelemetryOverlay.onDisplayModeChanged(this);
            if (!Prefs.linkEnabled(this)) {
                if (!TelemetryOverlay.hasUsageStatsPermission(this)) {
                    toast(L.t("Needs usage access"));
                } else {
                    toast(L.t("Active on Launcher — camera auto-hide needs Vehicle data link"));
                }
            } else {
                toast(L.t("Active — shown on Launcher only"));
            }
        } else if (!Prefs.linkEnabled(this)) {
            toast(Prefs.telemetryAutoHideInApp(this)
                    ? L.t("Floating telemetry on over other apps (turn on Vehicle data link for camera auto-hide)")
                    : L.t("Floating telemetry on (turn on Vehicle data link for camera auto-hide)"));
        } else {
            toast(Prefs.telemetryAutoHideInApp(this)
                    ? L.t("Floating telemetry on — appears over other apps")
                    : L.t("Floating telemetry on"));
        }
    }

    private void openOverlayPermissionSetting() {
        try {
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } catch (Throwable t) {
            toast(L.t("Could not open settings"));
        }
    }

    private void select(int index) {
        int previous = tab;
        boolean adjacent = overlay == null && Math.abs(previous - index) == 1 && navView.isShown();
        if (previous == TAB_TRIPS) saveTripsScroll();
        if (previous == TAB_CHARGE) saveChargeScroll();
        tab = index;
        overlay = null;
        setChrome(false);
        titleView.setText(appTitle());
        String theme = Prefs.dashboardTheme(this);
        int accent = Prefs.newThemeAccent(this);
        if (!theme.equals(navigationTheme)) {
            navigationTheme = theme;
            navView.artwork(selectedArtwork(accent), xtremeNav && !appearanceLight ? new XtremeTab(false) : null);
        }
        for (int i = 0; i < tabViews.length; i++) {
            boolean selected = i == index;
            LinearLayout button = tabViews[i];
            button.setSelected(selected);
            int textColor = appearanceLight ? (selected ? Kit.ACCENT : Ui.TEXT_VALUE)
                    : xtremeNav ? 0xFFF5F5F5 : selected ? (accent != 0 ? accent : Ui.TEXT_SELECTED) : 0xCCFFFFFF;
            int iconColor = appearanceLight || xtremeNav || !selected ? textColor : accent != 0 ? accent : 0xFFFFFFFF;
            ((TextView)button.getChildAt(1)).setTextColor(textColor);
            ((ImageView)button.getChildAt(0)).setColorFilter(iconColor, PorterDuff.Mode.SRC_IN);
        }
        NavigationPage page = preparePage();
        // The next frame commits the tab, header and content together.
        if (page.getParent() != content) {
            content.removeAllViews();
            content.addView(page);
        }
        navView.select(index);
        animateTabSelection(adjacent);
    }

    private android.graphics.drawable.Drawable selectedArtwork(int accent) {
        if (appearanceLight) return Ui.round(Kit.ACCENT_SOFT, 12, this);
        if (xtremeNav) return new XtremeTab(true);
        if (accent != 0 || Prefs.typeRTheme(this)) {
            GradientDrawable selected = new GradientDrawable();
            selected.setColor(accent != 0 ? 0xFF1B252F : 0xFF2C1115);
            selected.setStroke(Ui.dp(this, 1), accent != 0 ? accent : 0xFFD92235);
            return selected;
        }
        if (Prefs.grTheme(this)) {
            android.graphics.drawable.LayerDrawable selected = new android.graphics.drawable.LayerDrawable(
                    new android.graphics.drawable.Drawable[] {
                        new android.graphics.drawable.ColorDrawable(0xFF181818),
                        new android.graphics.drawable.ColorDrawable(0xFFF01829)
                    });
            selected.setLayerInset(1, Ui.dp(this, 8), Ui.dp(this, 52), Ui.dp(this, 8), 0);
            return selected;
        }
        return getDrawable(res("tab_selected_bg"));
    }

    /** Angular orange/graphite artwork for the XTREME navigation strip. */
    private static final class XtremeTab extends android.graphics.drawable.Drawable {
        private final boolean active;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Path path = new android.graphics.Path();
        private android.graphics.LinearGradient fill;
        private int fillHeight;
        XtremeTab(boolean active) { this.active = active; }
        @Override protected void onBoundsChange(android.graphics.Rect b) {
            float w=b.width(),h=b.height(),skew=Math.min(w*.12f,h*.22f);
            path.rewind();
            if(w<=0 || h<=0) { fill=null; return; }
            path.moveTo(b.left+skew+2,b.top+2); path.lineTo(b.right-2,b.top+2);
            path.lineTo(b.right-skew-2,b.bottom-2); path.lineTo(b.left+2,b.bottom-2); path.close();
            if (fill == null || fillHeight != b.height()) {
                fillHeight = b.height();
                fill = new android.graphics.LinearGradient(0,0,0,fillHeight,
                        active?0xFFFF9829:0xFF282B30, active?0xFFD74A00:0xFF090A0C, android.graphics.Shader.TileMode.CLAMP);
            }
        }
        @Override public void draw(Canvas canvas) {
            if (fill == null) return;
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(fill);
            canvas.drawPath(path,paint); paint.setShader(null);
            paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(1.5f);paint.setColor(active?0xFFFFC277:0xFF55585D);
            canvas.drawPath(path,paint);
        }
        @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); invalidateSelf(); }
        @Override public void setColorFilter(android.graphics.ColorFilter filter) { paint.setColorFilter(filter); invalidateSelf(); }
        @Override public int getOpacity() { return android.graphics.PixelFormat.TRANSLUCENT; }
    }

    private void saveTripsScroll() {
        if (tripsList == null || !tripsList.isAttachedToWindow() || tripsList.getChildCount() == 0) return;
        tripsFirst = tripsList.getFirstVisiblePosition();
        View c = tripsList.getChildAt(0);
        tripsTop = c == null ? 0 : c.getTop() - tripsList.getPaddingTop();
    }

    private int chargeFirst, chargeTop;

    private void saveChargeScroll() {
        if (chargeList == null || !chargeList.isAttachedToWindow() || chargeList.getChildCount() == 0) return;
        chargeFirst = chargeList.getFirstVisiblePosition();
        chargeTop = chargeList.getChildAt(0).getTop() - chargeList.getPaddingTop();
    }

    private NavigationPage preparePage() {
        NavigationPage page = pages[tab];
        if (page == null) page = pages[tab] = new NavigationPage(this);
        if (page.dirty) {
            pageRefresh = null;
            pageBack = null;
            View body;
            switch (tab) {
                case TAB_THIS: body = thisTripPage(); break;
                case TAB_TRIPS: saveTripsScroll(); tripsList = null; body = myTripsPage(); break;
                case TAB_ATTAIN: body = attainmentPage(); break;
                case TAB_CHARGE: saveChargeScroll(); chargeList = null; body = chargingPage(); break;
                case TAB_TWEAKS: body = tweaksPage(); break;
                default: body = statisticsPage(); break;
            }
            page.removeAllViews();
            page.addView(body);
            page.refresh = pageRefresh;
            page.back = pageBack;
            page.dirty = false;
        } else {
            pageRefresh = page.refresh;
            pageBack = page.back;
            if (pageRefresh != null) pageRefresh.run();
        }
        return page;
    }

    // A data refresh replaces only the selected tab's body.
    private void renderCurrentTab() {
        if (overlay != null || pages[tab] == null) return;
        pages[tab].dirty = true;
        preparePage();
    }

    private void stopNavigationClock() {
        if (navigationAnimator == null) return;
        navigationAnimator.removeAllUpdateListeners();
        navigationAnimator.removeAllListeners();
        navigationAnimator.cancel();
        navigationAnimator = null;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_RUNNING_LOW) return;
        for (int i = 0; i < pages.length; i++) {
            if (pages[i] == null || pages[i].getParent() != null) continue;
            pages[i] = null;
            if (i == TAB_TRIPS) tripsList = null;
            if (i == TAB_CHARGE) chargeList = null;
        }
    }

        private void settleNavigation() {
        stopNavigationClock();
        if (navView != null) navView.selectionProgress(1f);
    }

    private void animateTabSelection(boolean adjacent) {
        float start = navigationAnimator == null ? 0f : navView.selectionProgress();
        stopNavigationClock();
        if (!adjacent || !resumed || !navView.isLaidOut() || !navView.isShown()
                || !android.animation.ValueAnimator.areAnimatorsEnabled()
                || !navigationBudget.available(android.os.SystemClock.uptimeMillis())) {
            navView.selectionProgress(1f);
            return;
        }
        android.view.accessibility.AccessibilityManager accessibility =
                (android.view.accessibility.AccessibilityManager)getSystemService(ACCESSIBILITY_SERVICE);
        if (!SharedMotionController.animateTabSelection(Prefs.motionMode(this),
                accessibility != null && accessibility.isTouchExplorationEnabled(),
                PerformanceDashboard.motionSafe())) {
            navView.selectionProgress(1f);
            return;
        }
        SharedMotionController.NavigationProfile profile = Prefs.navigationProfile(navigationTheme);
        try {
            navigationBudget.begin();
            navigationAnimator = android.animation.ValueAnimator.ofFloat(0f, 1f);
            navigationAnimator.setDuration(profile.duration);
            navigationAnimator.setInterpolator(new android.view.animation.DecelerateInterpolator(profile.deceleration));
            navigationAnimator.addUpdateListener(animation -> {
                if (!navigationBudget.frame(android.os.SystemClock.uptimeMillis()) || !PerformanceDashboard.motionSafe()) {
                    settleNavigation();
                    return;
                }
                navView.selectionProgress(start + (1f - start) * animation.getAnimatedFraction());
            });
            navigationAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(android.animation.Animator animation) { settleNavigation(); }
            });
            navView.selectionProgress(start);
            navigationAnimator.start();
        } catch (RuntimeException failure) {
            android.util.Log.w("TripNavigation", "Settling tab selection immediately", failure);
            settleNavigation();
        }
    }

private void leaveTabs() {
        if (overlay == null) {
            if (tab == TAB_TRIPS) saveTripsScroll();
            if (tab == TAB_CHARGE) saveChargeScroll();
        }
        settleNavigation();
        content.removeAllViews();
    }

    private void showOverlay(String which) {
        leaveTabs();
        if ("settings".equals(which) && !"settings".equals(overlay)) SettingsPage.resetScroll();
        overlay = which;
        pageRefresh = null;
        pageBack = null;
        setChrome(true);
        if ("settings".equals(which)) {
            titleView.setText(L.t("Setting"));
            content.addView(settingsPage());
        } else {
            titleView.setText(L.t("Driving Behavior Q&A"));
            content.addView(qaPage());
        }
    }

    private void closeOverlay() {
        if ("settings".equals(overlay)) {
            // Settings can change language, theme, currency, instrument choices or recorder options.
            java.util.Arrays.fill(pages, null);
            tripsList = chargeList = null;
        }
        content.removeAllViews();
        overlay = null;
        select(tab);
        refreshAppearance(false);
    }

    /** The name of the vehicle data source as shown to the user (the code compares the English names). */
    private static String vehicleName(String name) {
        if ("BYD API via helper".equals(name)) return L.t("BYD API via helper");
        if ("GPS only".equals(name)) return L.t("GPS only");
        if ("BYD framework API".equals(name)) return L.t("BYD framework API");
        if ("autoservice binder".equals(name)) return L.t("autoservice binder");
        if ("none".equals(name)) return L.t("none");
        return name;
    }

    // ---- This Trip -------------------------------------------------------------------------
    private View thisTripPage() {
        return ThisTripPage.build(this, new ThisTripPage.Host() {
            @Override public List<Trip> trips() {
                return trips;
            }

            @Override public void openTrip(Trip t) {
                showDetail(t);
            }

            @Override public void openSetting() {
                showOverlay("settings");
            }

            @Override public void refresher(Runnable r) {
                pageRefresh = r;
            }
        });
    }

    // ---- My Trips --------------------------------------------------------------------------
    private View myTripsPage() {
        return MyTripsPage.build(this, new MyTripsPage.Host() {
            @Override public List<Trip> trips() {
                return trips;
            }

            @Override public void openTrip(Trip t) {
                showDetail(t);
            }

            @Override public void exportCsv() {
                MainActivity.this.exportCsv();
            }

            @Override public void confirmRestore() {
                MainActivity.this.confirmRestore();
            }

            @Override public int emptyImage() {
                return res("empty_trips");
            }

            @Override public void listBuilt(ListView list) {
                tripsList = list;
            }

            @Override public int scrollFirst() {
                return tripsFirst;
            }

            @Override public int scrollTop() {
                return tripsTop;
            }
        });
    }

    // ---- Attainment ------------------------------------------------------------------------
    private View attainmentPage() {
        return AttainmentPage.build(this, trips);
    }

    // ---- Statistics ------------------------------------------------------------------------
    private View statisticsPage() {
        return StatisticsPage.build(this, trips, new StatisticsPage.Host() {
            @Override public void redraw() {
                renderCurrentTab();
            }
        });
    }

    // ---- trip detail -----------------------------------------------------------------------
    private void showDetail(final Trip t) {
        leaveTabs();
        overlay = "detail";
        pageRefresh = null;
        setChrome(true);
        titleView.setText(L.t("Trip details"));
        content.addView(TripDetailPage.build(this, t));
        exportButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                exportGpx(t);
            }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                confirmDelete(t);
            }
        });
        exportButton.setVisibility(View.VISIBLE);
        deleteButton.setVisibility(View.VISIBLE);
    }

    // ---- Tweaks ----------------------------------------------------------------------------
    private View tweaksPage() {
        return TweaksPage.build(this, new TweaksPage.Host() {
            @Override public void openSetting() {
                showOverlay("settings");
            }

            @Override public void confirmModemReboot() {
                MainActivity.this.confirmModemReboot();
            }

            @Override public void refresher(Runnable r) {
                pageRefresh = r;
            }

            @Override public void backHandler(BackHandler h) {
                pageBack = h;
            }
        });
    }

    // ---- Charging --------------------------------------------------------------------------
    private View chargingPage() {
        return ChargingPage.build(this, new ChargingPage.Host() {
            @Override public void listBuilt(ListView list) {
                chargeList = list;
                list.setSelectionFromTop(chargeFirst, chargeTop);
            }

            @Override public List<Charge> charges() {
                return charges;
            }

            @Override public List<Trip> trips() {
                return trips;
            }

            @Override public void openCharge(Charge ch, double kwhPerPercent) {
                showChargeDetail(ch, kwhPerPercent);
            }

            @Override public int emptyImage() {
                return res("empty_trips");
            }
        });
    }

    private void showChargeDetail(final Charge c, double kwhPerPct) {
        leaveTabs();
        overlay = "detail";
        pageRefresh = null;
        setChrome(true);
        titleView.setText(L.t("Charging details"));
        content.addView(ChargeDetailPage.build(this, c, kwhPerPct,()->{
            showChargeDetail(c,kwhPerPct);
            loadTrips(null);
        }));
        placeButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                MapLink.openPlace(MainActivity.this, c.lat, c.lon);
            }
        });
        deleteButton.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
                Ui.show(new AlertDialog.Builder(MainActivity.this)
                        .setMessage(L.t("Delete this charging session permanently?"))
                        .setPositiveButton(L.t("Delete"), new android.content.DialogInterface.OnClickListener() {
                            @Override public void onClick(android.content.DialogInterface d, int w) {
                                TripDb.get(MainActivity.this).deleteCharge(c.id);
                                closeOverlay();
                                loadTrips(null);
                            }
                        })
                        .setNegativeButton(L.t("Cancel"), null));
            }
        });
        placeButton.setVisibility(!Double.isNaN(c.lat) && !Double.isNaN(c.lon) ? View.VISIBLE : View.GONE);
        deleteButton.setVisibility(View.VISIBLE);
    }

    // ---- settings and Q&A ------------------------------------------------------------------
    private View settingsPage() {
        return SettingsPage.build(this, new SettingsPage.Host() {
            @Override public void toast(String s) {
                MainActivity.this.toast(s);
            }

            @Override public void rebuildSoon() {
                refreshSettingsSoon();
            }
            @Override public void changeAppearance(){refreshAppearance(true);}

            @Override public String languageName() {
                return MainActivity.this.languageName();
            }

            @Override public void showLanguageDialog() {
                MainActivity.this.showLanguageDialog();
            }

            @Override public String updateText() {
                return MainActivity.this.updateText();
            }

            @Override public String channelDescription() {
                return MainActivity.this.channelDescription();
            }

            @Override public void checkForUpdates() {
                MainActivity.this.checkForUpdates();
            }

            @Override public void showChannelDialog() {
                MainActivity.this.showChannelDialog();
            }

            @Override public void bindUpdateViews(TextView updates, TextView channel) {
                updatesValue = updates;
                channelValue = channel;
            }

            @Override public void toggleRecorder() {
                if (RecorderService.live.running) {
                    stopService(new Intent(MainActivity.this, RecorderService.class));
                } else {
                    startRecorder();
                }
                ui.postDelayed(new Runnable() {
                    @Override public void run() {
                        if (overlay != null) showOverlay("settings");
                    }
                }, 800);
            }

            @Override public String vehicleName(String raw) {
                return MainActivity.vehicleName(raw);
            }

            @Override public void selfTest() {
                MainActivity.this.selfTest();
            }

            @Override public void toggleLink() {
                if (Prefs.linkEnabled(MainActivity.this)) {
                    HelperLauncher.disable(MainActivity.this);
                    toast(L.t("Vehicle data link turned off"));
                    refreshSettingsSoon();
                } else if (Prefs.linkConsented(MainActivity.this)) {
                    HelperLauncher.enable(MainActivity.this);
                    toast(L.t("Connecting to the car's data service..."));
                    refreshSettingsSoon();
                } else {
                    confirmEnableLink();
                }
            }

            @Override public void reconnect() {
                HelperLauncher.ensureAsync(MainActivity.this, true);
                toast(L.t("Reconnecting..."));
                refreshSettingsSoon();
            }

            @Override public void forgetKey() {
                HelperLauncher.disable(MainActivity.this);
                HelperLauncher.forgetKey(MainActivity.this);
                toast(L.t("Key removed and link turned off"));
                refreshSettingsSoon();
            }

            @Override public boolean locationAllowed() {
                return checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                        == PackageManager.PERMISSION_GRANTED;
            }

            @Override public void requestLocation() {
                requestPerms(true);
            }

            @Override public void openAutostart() {
                MainActivity.this.openAutostart();
            }

            @Override public void showPriceDialog() {
                MainActivity.this.showPriceDialog();
            }

            @Override public void toggleBackup(boolean on) {
                Prefs.setAutoBackup(MainActivity.this, on);
                if (on) MainActivity.this.backupNow(false);
                toast(on ? L.t("Automatic backup turned on") : L.t("Automatic backup turned off"));
                refreshSettingsSoon();
            }

            @Override public void backupNow() {
                MainActivity.this.backupNow(true);
            }

            @Override public void confirmRestore() {
                MainActivity.this.confirmRestore();
            }

            @Override public void exportCsv() {
                MainActivity.this.exportCsv();
            }

            @Override public void refresher(Runnable r) {
                pageRefresh = r;
            }
        });
    }

    /** The language choice as shown in the Language row (the language names are always in their own language). */
    private String languageName() {
        String v = L.setting(this);
        if (!L.AUTO.equals(v)) return L.nameOf(v);
        return L.t("Automatic (follows the head unit)") + " - " + L.nameOf(L.current());
    }

    /** A language's own name for the list, with a direction mark so it sits right in Arabic and in left-to-right text. */
    private static String languageLabel(String code) {
        boolean arabicName = L.AR.equals(code);
        if (L.isArabic() && !arabicName) return "\u200F" + L.nameOf(code);
        if (!L.isArabic() && arabicName) return "\u200E" + L.nameOf(code);
        return L.nameOf(code);
    }

    private void showLanguageDialog() {
        final String[] values = {L.AUTO, L.TH, L.EN, L.AR, L.RU};
        String[] labels = {L.t("Automatic (follows the head unit)"), languageLabel(L.TH), languageLabel(L.EN), languageLabel(L.AR), languageLabel(L.RU)};
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Language"))
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        L.setSetting(MainActivity.this, values[which]);
                        recreate(); // every screen is rebuilt in the new language
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    // ---- updates (auto check, user-confirmed install) ------------------------------------------

    private boolean hasNewerUpdate() {
        return cachedUpdate != null && cachedUpdate.error == null && cachedUpdate.latest != null
                && Updates.channel(this).equals(checkedChannel)
                && Updates.compare(Updates.installed(this), cachedUpdate.latest) > 0;
    }

    private void refreshUpdateButton() {
        if (updateButton != null) {
            updateButton.setVisibility(overlay == null && hasNewerUpdate() ? View.VISIBLE : View.GONE);
            if (hasNewerUpdate()) {
                updateButton.setContentDescription(L.f("Update available: %s", cachedUpdate.latest.build.display()));
            }
        }
        if (updatesValue != null) updatesValue.setText(updateText());
    }

    private String updateText() {
        String text = L.f("Installed: %1$s%2$s   -   following: %3$s", Updates.installedDisplayName(this),
                Updates.installed(this) == null ? " " + L.t("(not a release build)") : "",
                Updates.channelTitle(Updates.channel(this)));
        if (hasNewerUpdate()) text += "\n" + L.f("Update available: %s", cachedUpdate.latest.build.display());
        return text;
    }

    private String channelDescription() {
        return Updates.DEV.equals(Updates.channel(this))
                ? L.t("Beta: the newest builds, made for testing, may contain bugs")
                : L.t("Stable: tested builds (recommended)");
    }

    private void showChannelDialog() {
        final String[] values = {Updates.STABLE, Updates.DEV};
        String[] labels = {L.t("Stable - tested builds (recommended)"), L.t("Beta - the newest builds, for testing")};
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Update channel"))
                .setItems(labels, new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int which) {
                        Prefs.setUpdateChannel(MainActivity.this, values[which]);
                        refreshUpdateButton();
                        if (channelValue != null) channelValue.setText(channelDescription());
                        checkForUpdates(); // offers the newest build of that channel, which may mean switching
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    private void showInfo(String message) {
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Updates"))
                .setMessage(message)
                .setPositiveButton(L.t("OK"), null));
    }

    private void checkForUpdates() {
        checkForUpdates(true);
    }

    private void checkForUpdates(boolean interactive) {
        if (checkingUpdates) {
            if (interactive) {
                interactiveUpdateCheck = true;
                toast(L.t("Checking for updates..."));
            }
            return;
        }
        if (updateBusy) return;
        updateBusy = true;
        checkingUpdates = true;
        interactiveUpdateCheck = interactive;
        final String channel = Updates.channel(this);
        if (interactive) toast(L.t("Checking for updates..."));
        new Thread(new Runnable() {
            @Override public void run() {
                final Updates.Check c = Updates.check(MainActivity.this, channel);
                ui.post(new Runnable() {
                    @Override public void run() {
                        updateBusy = false;
                        checkingUpdates = false;
                        boolean show = interactiveUpdateCheck;
                        interactiveUpdateCheck = false;
                        if (isFinishing() || isDestroyed()) return;
                        if (!channel.equals(Updates.channel(MainActivity.this))) {
                            checkForUpdates(show);
                            return;
                        }
                        checkedChannel = channel;
                        lastUpdateCheck = android.os.SystemClock.elapsedRealtime();
                        // A transient network failure must not erase a known available update.
                        if (c.error == null || cachedUpdate == null || cachedUpdate.latest == null
                                || !channel.equals(cachedUpdate.latest.build.channel)) cachedUpdate = c;
                        refreshUpdateButton();
                        if (show && hasWindowFocus()) showUpdateResult(channel, c);
                    }
                });
            }
        }).start();
    }

    private void showUpdateResult(String channel, Updates.Check c) {
        String chName = Updates.channelTitle(channel);
        if (c.error != null) {
            showInfo(L.f("Could not check for updates: %s", c.error));
            return;
        }
        if (c.latest == null) {
            showInfo(L.f("No %s build has been published yet.", chName));
            return;
        }
        final Updates.Release r = c.latest;
        Updates.Build mine = Updates.installed(this);
        int cmp = Updates.compare(mine, r);
        if (cmp == 0) {
            showInfo(L.f("You have the latest %1$s build: %2$s.", chName, r.build.display()));
            return;
        }
        String when = r.publishedMs > 0
                ? " (" + new SimpleDateFormat("d MMM yyyy", L.dateLocale()).format(new Date(r.publishedMs)) + ")" : "";
        StringBuilder msg = new StringBuilder();
        if (cmp > 0) {
            msg.append(L.f("A newer %1$s build is available: %2$s%3$s.", chName, r.build.display(), when));
        } else {
            msg.append(L.f("The latest %1$s build is %2$s%3$s, which is older than the installed build %4$s. "
                    + "Install it anyway?", chName, r.build.display(), when, Updates.installedDisplayName(this)));
        }
        msg.append("\n").append(L.f("Installed: %s", Updates.installedDisplayName(this)));
        if (cmp > 0) {
            String changes = Updates.changesSince(c.all, channel, mine, r);
            if (!changes.isEmpty()) {
                msg.append("\n\n").append(L.t("What's new"));
                for (String line : changes.split("\n")) msg.append('\n').append(line.isEmpty() ? "" : L.ltr(line));
            }
        }
        if (mine != null && !mine.channel.equals(channel)) {
            msg.append("\n\n").append(L.f("This switches the app from %1$s to %2$s.",
                    Updates.channelTitle(mine.channel), chName));
        }
        if (Updates.DEV.equals(channel)) {
            msg.append("\n\n").append(L.t("Beta builds are made for testing and may contain bugs. Going back to Stable "
                    + "later usually works but cannot be guaranteed if a dev build changed how trips are stored "
                    + "(your backup in Documents/TripRecorderNG stays safe)."));
        }
        msg.append("\n\n").append(L.t("The app restarts during the update. BYD switches its auto-start setting "
                + "back on at every install: afterwards turn EV TripLog OFF in 'Disable background Apps' "
                + "and restart the head unit once."));
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Update available"))
                .setMessage(msg.toString())
                .setPositiveButton(L.t("Install"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        startUpdate(r);
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    /** Downloads the build, checks it, saves a backup and installs it through the car's loopback debugging. */
    private void startUpdate(final Updates.Release r) {
        if (updateBusy) return;
        double speed = RecorderService.live.speed;
        if (!Double.isNaN(speed) && speed >= 5) {
            showInfo(L.t("Update only while the car is parked."));
            return;
        }
        if (!Prefs.linkEnabled(this)) {
            showInfo(L.t("Installing needs the Vehicle data link: turn it on in Setting first. The app installs "
                    + "the update through the car's network debugging."));
            return;
        }
        updateBusy = true;
        final Context app = getApplicationContext();
        final java.util.concurrent.atomic.AtomicBoolean cancel = new java.util.concurrent.atomic.AtomicBoolean(false);
        final AlertDialog progress = Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.f("Installing %s", r.build.display()))
                .setMessage(L.t("Downloading..."))
                .setCancelable(false)
                .setNegativeButton(L.t("Cancel"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        cancel.set(true);
                    }
                }));
        final long[] lastShown = {0};
        new Thread(new Runnable() {
            private void say(final String text, final boolean last) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        if (progress.isShowing()) {
                            progress.setMessage(text);
                            if (last && progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE) != null) {
                                progress.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).setEnabled(false);
                            }
                        }
                    }
                });
            }

            private void fail(final String why) {
                ui.post(new Runnable() {
                    @Override public void run() {
                        updateBusy = false;
                        if (progress.isShowing()) progress.dismiss();
                        if (!isFinishing() && !isDestroyed()) showInfo(why);
                    }
                });
            }

            @Override public void run() {
                try {
                    File apk = Updates.download(app, r, new Updates.Progress() {
                        @Override public void onProgress(long done, long total) {
                            long now = System.currentTimeMillis();
                            if (now - lastShown[0] < 400) return;
                            lastShown[0] = now;
                            say(total > 0 ? L.f("Downloading... %d%%", (int) (done * 100 / total)) : L.t("Downloading..."),
                                    false);
                        }

                        @Override public boolean cancelled() {
                            return cancel.get();
                        }
                    });
                    if (cancel.get()) throw new Updates.Cancelled();
                    say(L.t("Checking the file..."), true);
                    String bad = Updates.verifyApk(app, apk, r.build.name());
                    if (bad != null) {
                        fail(bad);
                        return;
                    }
                    try {
                        Backup.writeMissing(app); // the trips are saved before anything is replaced
                    } catch (Throwable t) {
                        Diag.log("backup before update failed", t);
                        fail(L.t("The update failed."));
                        return;
                    }
                    if (cancel.get()) throw new Updates.Cancelled();
                    double currentSpeed = RecorderService.live.speed;
                    if (!Double.isNaN(currentSpeed) && currentSpeed >= 5) {
                        fail(L.t("Update only while the car is parked."));
                        return;
                    }
                    say(L.t("Installing... the app restarts in a moment."), true);
                    AdbLoopback.Result res = Updates.install(app, apk);
                    // only reached when this app was not replaced
                    Diag.log("update install result: " + res.status + " | " + res.output.trim() + " | " + res.detail);
                    fail(installFailure(res));
                } catch (Updates.Cancelled c) {
                    ui.post(new Runnable() {
                        @Override public void run() {
                            updateBusy = false;
                            if (progress.isShowing()) progress.dismiss();
                        }
                    });
                } catch (IOException e) {
                    Diag.log("update download failed", e);
                    fail(L.f("The update failed: %s", e.getMessage()));
                } catch (Throwable t) {
                    Diag.log("update failed", t);
                    fail(L.t("The update failed."));
                }
            }
        }).start();
    }

    private String installFailure(AdbLoopback.Result res) {
        switch (res.status) {
            case UNREACHABLE:
                return L.t("The car's network debugging could not be reached. Check Setting > Vehicle data link.");
            case REFUSED:
                return L.t("The car refused this app's debugging key. Turn the Vehicle data link off and on again.");
            case WAITING_FOR_APPROVAL:
                return L.t("The car did not answer in time. If the app restarts by itself, the update worked.");
            case ERROR:
                return L.f("The update failed: %s", res.detail);
            default:
                // the installer's answer: "Failure [...]" or a Java stack trace; the first line is enough here
                String out = res.output.trim();
                if (out.isEmpty()) return L.t("The update did not finish.");
                int nl = out.indexOf('\n');
                String first = nl > 0 ? out.substring(0, nl).trim() : out;
                if (first.equals("Success")) return L.t("The update was installed. If the app does not open by "
                        + "itself, open it again.");
                if (first.length() > 160) first = first.substring(0, 160) + "...";
                return L.f("The update failed: %s", first) + (nl > 0 ? "\n" + L.t("Details are in the log file.") : "");
        }
    }

    private View qaPage() {
        return QaPage.build(this);
    }

    // ---- actions ---------------------------------------------------------------------------
    private void refreshSettingsSoon() {
        ui.postDelayed(new Runnable() {
            @Override public void run() {
                if ("settings".equals(overlay)) showOverlay("settings");
            }
        }, 400);
    }

    private void confirmEnableLink() {
        confirmEnableLink(false);
    }

    /** The explanation and consent for the Vehicle data link; {@code firstRun} is the question asked at opening. */
    private AlertDialog confirmEnableLink(boolean firstRun) {
        return Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Turn on Vehicle data link?"))
                .setMessage(L.t("This adds battery, energy, odometer and ignition data to your trips.\n\n"
                        + "To get them, EV TripLog uses the car's own network debugging (ADB) on "
                        + "this head unit to start a small helper. Depending on the head unit, the car "
                        + "may ask you to allow debugging for this app (tick \"Always allow\" and tap "
                        + "Allow); on some units it is accepted automatically. After that the helper "
                        + "starts by itself each time the car boots.\n\n"
                        + "You can switch it off here at any time (this stops the helper), and "
                        + "\"Forget\" deletes the app's key."))
                .setPositiveButton(L.t("Turn on"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Prefs.setLinkConsented(MainActivity.this);
                        HelperLauncher.enable(MainActivity.this);
                        toast(L.t("Connecting to the car's data service..."));
                        ui.postDelayed(new Runnable() {
                            @Override public void run() {
                                if ("settings".equals(overlay)) showOverlay("settings");
                            }
                        }, 600);
                    }
                })
                .setNegativeButton(firstRun ? L.t("Not now") : L.t("Cancel"), null));
    }

    private EditText priceField(LinearLayout box, String label, String hint, String value, boolean decimal) {
        TextView t = Ui.text(this, label, 15, 0xFF8A8F98);
        t.setPadding(0, Ui.dp(this, 12), 0, Ui.dp(this, 2));
        box.addView(t);
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setHintTextColor(0x55FFFFFF);
        e.setSingleLine(true);
        e.setText(value);
        e.setInputType(decimal ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                : InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        box.addView(e);
        return e;
    }

    /** Asks for the electricity price per kWh, the fuel price per litre and the currency label. */
    private void showPriceDialog() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(Ui.dp(this, 24), Ui.dp(this, 8), Ui.dp(this, 24), 0);
        double ep = Prefs.elecPriceSet(this), fp = Prefs.fuelPriceSet(this);
        // the on-screen keypad covers the fields, so show what has been typed on a line above them
        final TextView summary = Ui.text(this, "", 16, Ui.GREEN);
        summary.setPadding(0, Ui.dp(this, 4), 0, 0);
        box.addView(summary);
        final EditText cur = priceField(box, L.t("Currency"), "THB", Prefs.currency(this), false);
        final EditText elec = priceField(box, L.t("Electricity price per kWh"),
                L.f("default %s", trimNumber(Cost.DEFAULT_ELEC_PRICE)),
                Double.isNaN(ep) ? "" : trimNumber(ep), true);
        final int fuelLabelIndex = box.getChildCount();
        final EditText fuel = priceField(box, L.t("Fuel price per litre"),
                L.f("default %s", trimNumber(Cost.DEFAULT_FUEL_PRICE)),
                Double.isNaN(fp) ? "" : trimNumber(fp), true);
        if (Prefs.ATTO3_EDITION) {
            box.getChildAt(fuelLabelIndex).setVisibility(View.GONE);
            fuel.setVisibility(View.GONE);
        }
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence c, int a, int b, int d) { }
            @Override public void afterTextChanged(android.text.Editable e) {
                String code = cur.getText().toString().trim();
                if (code.isEmpty()) code = "THB";
                String el = cleanPrice(elec.getText().toString()), fu = cleanPrice(fuel.getText().toString());
                if (Prefs.ATTO3_EDITION) {
                    summary.setText(L.t("Electricity price per kWh") + ": " + (el.isEmpty() ? trimNumber(Cost.DEFAULT_ELEC_PRICE) : el) + " " + code);
                    return;
                }
                summary.setText(L.f("Electricity %1$s     Fuel %2$s",
                        L.per((el.isEmpty() ? trimNumber(Cost.DEFAULT_ELEC_PRICE) : el) + " " + code, L.t("kWh"))
                                + (el.isEmpty() ? L.t(" (default)") : ""),
                        L.per((fu.isEmpty() ? trimNumber(Cost.DEFAULT_FUEL_PRICE) : fu) + " " + code, L.t("L"))
                                + (fu.isEmpty() ? L.t(" (default)") : "")));
            }
        };
        cur.addTextChangedListener(watcher);
        elec.addTextChangedListener(watcher);
        fuel.addTextChangedListener(watcher);
        watcher.afterTextChanged(null);
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Energy prices"))
                .setMessage(L.t("Used to work out what each trip and each charge cost. Leave a price empty to "
                        + "use the default. The cost counts the energy taken from the battery, so charging "
                        + "losses are not included."))
                .setView(box)
                .setPositiveButton(L.t("Save"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Prefs.setPrices(MainActivity.this, cleanPrice(elec.getText().toString()),
                                cleanPrice(fuel.getText().toString()), cur.getText().toString().trim());
                        toast(L.t("Prices saved"));
                        loadTrips(null);
                        refreshSettingsSoon();
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    /** A positive number as text, or empty if the input is not one. */
    private static String cleanPrice(String in) {
        try {
            double v = Double.parseDouble(in.trim());
            return v > 0 ? trimNumber(v) : "";
        } catch (NumberFormatException e) {
            return "";
        }
    }

    private static String trimNumber(double v) {
        String s = String.format(java.util.Locale.US, "%.5f", v);
        s = s.replaceAll("0+$", "");
        return s.endsWith(".") ? s.substring(0, s.length() - 1) : s;
    }

    private void backupNow(final boolean report) {
        new Thread(new Runnable() {
            @Override public void run() {
                int n = Backup.writeMissing(MainActivity.this);
                Backup.Status st = Backup.status(MainActivity.this);
                if (report) {
                    toast(n == 0 ? L.f("Everything is already backed up (%d files)", st.files)
                            : L.f("Backed up %1$d item(s) (%2$d files in %3$s)", n, st.files, L.ltr(st.dir.getPath())));
                }
                if (report) refreshSettingsSoon();
            }
        }).start();
    }

    private void confirmRestore() {
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Restore trips from backup?"))
                .setMessage(L.t("Trips found in the backup folder that are not in the app yet will be added. "
                        + "Existing trips are not changed."))
                .setPositiveButton(L.t("Restore"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        restoreNow();
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    private void restoreNow() {
        new Thread(new Runnable() {
            @Override public void run() {
                Backup.RestoreResult r = Backup.restore(MainActivity.this);
                ChargeRecorder.repairSplits(MainActivity.this, TripDb.get(MainActivity.this));
                toast(L.f("%1$d trip(s) and %2$d charging session(s) restored", r.restored, r.restoredCharges)
                        + (r.alreadyThere > 0 ? L.sep() + L.f("%d already in the app", r.alreadyThere) : "")
                        + (r.failed > 0 ? L.sep() + L.f("%d could not be read", r.failed) : ""));
                ui.post(new Runnable() {
                    @Override public void run() {
                        loadTrips(null);
                    }
                });
            }
        }).start();
    }

    private void confirmModemReboot() {
        Ui.show(new AlertDialog.Builder(this)
                .setTitle(L.t("Reboot the modem?"))
                .setMessage(L.t("The car's mobile connection drops for about a minute while the modem restarts."))
                .setPositiveButton(L.t("Reboot"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        Tweaks.rebootModem(MainActivity.this, "button");
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    private void confirmDelete(final Trip t) {
        Ui.show(new AlertDialog.Builder(this)
                .setMessage(L.t("Delete this trip permanently?"))
                .setPositiveButton(L.t("Delete"), new android.content.DialogInterface.OnClickListener() {
                    @Override public void onClick(android.content.DialogInterface d, int w) {
                        TripDb.get(MainActivity.this).delete(t.id);
                        closeOverlay();
                        loadTrips(null);
                    }
                })
                .setNegativeButton(L.t("Cancel"), null));
    }

    private void toast(final String s) {
        ui.post(new Runnable() {
            @Override public void run() {
                Toast.makeText(MainActivity.this, s, Toast.LENGTH_LONG).show();
            }
        });
    }

    private void exportGpx(final Trip t) {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    toast(L.f("Saved %s", L.ltr(Exporter.exportGpx(MainActivity.this, t).getPath())));
                } catch (Throwable e) {
                    Diag.log("gpx export failed", e);
                    toast(L.f("Export failed: %s", e.getMessage()));
                }
            }
        }).start();
    }

    private void exportCsv() {
        new Thread(new Runnable() {
            @Override public void run() {
                try {
                    toast(L.f("Saved %s", L.ltr(Exporter.exportCsv(MainActivity.this).getPath())));
                } catch (Throwable e) {
                    Diag.log("csv export failed", e);
                    toast(L.f("Export failed: %s", e.getMessage()));
                }
            }
        }).start();
    }

    private void selfTest() {
        new Thread(new Runnable() {
            @Override public void run() {
                VehicleProvider p = RecorderService.holder.provider;
                if (p == null) p = new VehicleProvider(MainActivity.this, null);
                final String report = p.probe();
                Vehicle v = p.get();
                final StringBuilder sb = new StringBuilder(report).append("\n\n");
                if (v != null) {
                    sb.append("speed ").append(Ui.f(v.speedKmh(), "%.1f")).append(" km/h\n");
                    sb.append("power level ").append(Ui.f(v.powerLevel(), "%.0f")).append('\n');
                    sb.append("battery ").append(Ui.f(v.socPercent(), "%.1f")).append(" %\n");
                    sb.append("energy counter ").append(Ui.f(v.totalElecConsumption(), "%.2f")).append('\n');
                    sb.append("driving time counter ").append(Ui.f(v.totalDrivingTime(), "%.1f")).append('\n');
                    sb.append("odometer ").append(Ui.f(v.odometerKm(), "%.1f")).append(" km\n");
                    sb.append("last error: ").append(v.lastError()).append('\n');
                }
                sb.append("\nGPS permission: ").append(
                        checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)
                                == PackageManager.PERMISSION_GRANTED ? "granted" : "NOT granted");
                ui.post(new Runnable() {
                    @Override public void run() {
                        Ui.show(new AlertDialog.Builder(MainActivity.this)
                                .setTitle(L.t("Self-test"))
                                .setMessage(sb.toString())
                                .setPositiveButton(L.t("OK"), null));
                    }
                });
            }
        }).start();
    }

    private void startRecorder() {
        try {
            startForegroundService(new Intent(this, RecorderService.class));
        } catch (Throwable t) {
            Diag.log("start failed", t);
        }
    }

    private void requestPerms(boolean force) {
        List<String> need = new ArrayList<>();
        String[] all = {
                android.Manifest.permission.ACCESS_FINE_LOCATION,
                android.Manifest.permission.ACCESS_COARSE_LOCATION,
                android.Manifest.permission.ACCESS_BACKGROUND_LOCATION,
                android.Manifest.permission.WRITE_EXTERNAL_STORAGE};
        for (String p : all) {
            if (force || checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) need.add(p);
        }
        if (!need.isEmpty()) requestPermissions(need.toArray(new String[0]), 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        super.onRequestPermissionsResult(code, perms, res);
        startRecorder();
    }

    private void openAutostart() {
        if (AutoStartRepair.busy) return;
        if (AutoStartRepair.moving()) {
            toast(L.t("Park the car before changing auto-start settings."));
            return;
        }
        Intent i = new Intent(Intent.ACTION_MAIN);
        i.setComponent(new ComponentName(AutoStartUi.PACKAGE,
                "com.byd.appstartmanagement.frame.AppStartManagement"));
        try {
            startActivity(i);
        } catch (Throwable t) {
            try {
                startActivity(new Intent(Settings.ACTION_APPLICATION_SETTINGS));
            } catch (Throwable t2) {
                toast(L.t("Could not open settings"));
            }
            return;
        }
        if (!Prefs.isMainUser()) {
            toast(L.t("Use the EV TripLog switch in the BYD menu."));
            return;
        }
        AutoStartRepair.busy = true;
        final Context app = getApplicationContext();
        new Thread(() -> {
            AutoStartRepair.Result result;
            try { result = AutoStartRepair.run(app); }
            catch (Throwable x) {
                Diag.log("auto-start repair failed", x);
                result = AutoStartRepair.Result.NOT_RECOGNIZED;
            }
            Diag.log("auto-start repair: " + result);
            boolean ok = result == AutoStartRepair.Result.FIXED || result == AutoStartRepair.Result.ALREADY_OFF;
            if (ok) {
                Prefs.markAutoStartSwitchOff(app);
                AutoStartRepair.returnToApp(app);
            } else if (result != AutoStartRepair.Result.MOVING) Prefs.clearAutoStartSwitchOff(app);
            AutoStartRepair.busy = false;
            final String message;
            switch (result) {
                case FIXED: case ALREADY_OFF:
                    message = L.t("EV TripLog switch is off. Restart the head unit to verify auto-start."); break;
                case ADB_UNAVAILABLE:
                    message = L.t("ADB is unavailable. Turn EV TripLog off manually in this menu."); break;
                case MOVING:
                    message = L.t("Park the car before changing auto-start settings."); break;
                default:
                    message = L.t("Could not verify the EV TripLog switch. Turn it off manually in this menu."); break;
            }
            ui.post(() -> {
                if (!isFinishing() && !isDestroyed()) {
                    toast(message);
                    if (resumed && "settings".equals(overlay)) refreshSettingsSoon();
                }
            });
        }, "AutoStartRepair").start();
    }

    // ---- title-bar glyphs ------------------------------------------------------------------
    /** A small monochrome panel icon with a directional chevron; follows the app's nav orientation. */
    static final class MenuPanelIcon extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private boolean bottom = true, visible = true;
        MenuPanelIcon(Context context) {
            super(context);
            p.setColor(Ui.TEXT_VALUE);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
        }
        void setState(boolean bottomNav,boolean navigationVisible) {
            bottom=bottomNav; visible=navigationVisible; invalidate();
        }
        @Override protected void onDraw(Canvas canvas) {
            float scale=Math.min(getWidth(),getHeight())/24f;
            canvas.save();
            canvas.translate((getWidth()-24*scale)/2,(getHeight()-24*scale)/2);
            canvas.scale(scale,scale);
            p.setStrokeWidth(1.7f);
            canvas.drawRoundRect(2.5f,3.5f,21.5f,20.5f,2.5f,2.5f,p);
            if(bottom){
                canvas.drawLine(3,15.5f,21,15.5f,p);
                float a=visible?8:11, b=visible?11:8;
                canvas.drawLine(9,a,12,b,p);canvas.drawLine(12,b,15,a,p);
                canvas.drawLine(7,18,9,18,p);canvas.drawLine(11,18,13,18,p);canvas.drawLine(15,18,17,18,p);
            }else{
                canvas.drawLine(8,4,8,20,p);
                float a=visible?16:13,b=visible?13:16;
                canvas.drawLine(a,9,b,12,p);canvas.drawLine(b,12,a,15,p);
                canvas.drawLine(5.2f,8,5.2f,10,p);canvas.drawLine(5.2f,12,5.2f,14,p);
            }
            canvas.restore();
        }
    }

    /** Small vector-style icons for the title bar, drawn with Canvas. */
    static final class GlyphView extends View {
        static final int BACK = 0;
        static final int HELP = 1;
        static final int GEAR = 2;
        static final int SHARE = 3;
        static final int PIN = 4;
        static final int TRASH = 5;
        static final int OVERLAY = 6;
        private final int kind;
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);

        GlyphView(Context c, int kind) {
            super(c);
            this.kind = kind;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeCap(Paint.Cap.ROUND);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(Ui.TEXT_VALUE);
            p.setStrokeWidth(2.4f * c.getResources().getDisplayMetrics().density);
        }

        void setColor(int color) {
            p.setColor(color);
            invalidate();
        }

        @Override protected void onDraw(Canvas c) {
            float w = getWidth();
            float h = getHeight();
            float cx = w / 2f;
            float cy = h / 2f;
            float r = Math.min(w, h) * 0.42f;
            switch (kind) {
                case SHARE:
                    c.drawLine(cx, cy + r * 0.35f, cx, cy - r, p);
                    c.drawLine(cx - r * 0.45f, cy - r * 0.55f, cx, cy - r, p);
                    c.drawLine(cx + r * 0.45f, cy - r * 0.55f, cx, cy - r, p);
                    c.drawLine(cx - r * 0.8f, cy + r * 0.2f, cx - r * 0.8f, cy + r * 0.85f, p);
                    c.drawLine(cx - r * 0.8f, cy + r * 0.85f, cx + r * 0.8f, cy + r * 0.85f, p);
                    c.drawLine(cx + r * 0.8f, cy + r * 0.85f, cx + r * 0.8f, cy + r * 0.2f, p);
                    break;
                case PIN:
                    c.drawCircle(cx, cy - r * 0.2f, r * 0.62f, p);
                    c.drawLine(cx - r * 0.5f, cy + r * 0.25f, cx, cy + r * 0.95f, p);
                    c.drawLine(cx + r * 0.5f, cy + r * 0.25f, cx, cy + r * 0.95f, p);
                    c.drawCircle(cx, cy - r * 0.2f, r * 0.2f, p);
                    break;
                case TRASH:
                    c.drawLine(cx - r * 0.9f, cy - r * 0.55f, cx + r * 0.9f, cy - r * 0.55f, p);
                    c.drawLine(cx - r * 0.3f, cy - r * 0.55f, cx - r * 0.3f, cy - r * 0.9f, p);
                    c.drawLine(cx + r * 0.3f, cy - r * 0.55f, cx + r * 0.3f, cy - r * 0.9f, p);
                    c.drawLine(cx - r * 0.3f, cy - r * 0.9f, cx + r * 0.3f, cy - r * 0.9f, p);
                    c.drawLine(cx - r * 0.65f, cy - r * 0.55f, cx - r * 0.5f, cy + r * 0.9f, p);
                    c.drawLine(cx - r * 0.5f, cy + r * 0.9f, cx + r * 0.5f, cy + r * 0.9f, p);
                    c.drawLine(cx + r * 0.5f, cy + r * 0.9f, cx + r * 0.65f, cy - r * 0.55f, p);
                    break;
                case OVERLAY: {
                    float rad = r * 0.22f;
                    c.drawRoundRect(cx - r * 0.95f, cy - r * 0.72f, cx + r * 0.95f, cy + r * 0.72f, rad, rad, p);
                    c.drawRoundRect(cx + r * 0.05f, cy - r * 0.42f, cx + r * 0.72f, cy + r * 0.14f, rad * 0.7f, rad * 0.7f, p);
                    break;
                }
                case BACK:
                    c.drawLine(cx + r * 0.35f, cy - r * 0.8f, cx - r * 0.45f, cy, p);
                    c.drawLine(cx - r * 0.45f, cy, cx + r * 0.35f, cy + r * 0.8f, p);
                    break;
                case HELP:
                    c.drawCircle(cx, cy, r, p);
                    Paint t = new Paint(Paint.ANTI_ALIAS_FLAG);
                    t.setColor(Ui.TEXT_VALUE);
                    t.setTextAlign(Paint.Align.CENTER);
                    t.setTextSize(r * 1.35f);
                    c.drawText("?", cx, cy + r * 0.48f, t);
                    break;
                default:
                    c.drawCircle(cx, cy, r * 0.42f, p);
                    for (int i = 0; i < 8; i++) {
                        double a = Math.PI * i / 4.0;
                        float x1 = cx + (float) Math.cos(a) * r * 0.72f;
                        float y1 = cy + (float) Math.sin(a) * r * 0.72f;
                        float x2 = cx + (float) Math.cos(a) * r;
                        float y2 = cy + (float) Math.sin(a) * r;
                        c.drawLine(x1, y1, x2, y2, p);
                    }
                    c.drawCircle(cx, cy, r * 0.72f, p);
            }
        }
    }
}
