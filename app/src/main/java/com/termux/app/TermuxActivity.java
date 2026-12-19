package com.termux.app;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.net.Uri;
import android.os.Bundle;
import android.os.IBinder;
import android.view.ContextMenu;
import android.view.ContextMenu.ContextMenuInfo;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.ListView;
import android.widget.RelativeLayout;
import android.widget.Toast;

import com.termux.R;
import com.termux.app.api.file.FileReceiverActivity;
import com.termux.app.terminal.TermuxActivityRootView;
import com.termux.app.terminal.TermuxTerminalSessionActivityClient;
import com.termux.app.terminal.io.TermuxTerminalExtraKeys;
import com.termux.shared.activities.ReportActivity;
import com.termux.shared.activity.ActivityUtils;
import com.termux.shared.activity.media.AppCompatActivityUtils;
import com.termux.shared.data.IntentUtils;
import com.termux.shared.android.PermissionUtils;
import com.termux.shared.data.DataUtils;
import com.termux.shared.termux.TermuxConstants;
import com.termux.shared.termux.TermuxConstants.TERMUX_APP.TERMUX_ACTIVITY;
import com.termux.app.activities.HelpActivity;
import com.termux.app.activities.SettingsActivity;
import com.termux.shared.termux.crash.TermuxCrashUtils;
import com.termux.shared.termux.settings.preferences.TermuxAppSharedPreferences;
import com.termux.app.terminal.TermuxSessionsListViewController;
import com.termux.app.terminal.io.TerminalToolbarViewPager;
import com.termux.app.terminal.TermuxTerminalViewClient;
import com.termux.shared.termux.extrakeys.ExtraKeysView;
import com.termux.shared.termux.interact.TextInputDialogUtils;
import com.termux.shared.logger.Logger;
import com.termux.shared.termux.TermuxUtils;
import com.termux.shared.termux.settings.properties.TermuxAppSharedProperties;
import com.termux.shared.termux.theme.TermuxThemeUtils;
import com.termux.shared.theme.NightMode;
import com.termux.shared.view.ViewUtils;
import com.termux.terminal.TerminalSession;
import com.termux.terminal.TerminalSessionClient;
import com.termux.view.TerminalView;
import com.termux.view.TerminalViewClient;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.drawerlayout.widget.DrawerLayout;
import androidx.viewpager.widget.ViewPager;

import java.util.Arrays;

/**
 * A terminal emulator activity.
 * <p/>
 * See
 * <ul>
 * <li>http://www.mongrel-phones.com.au/default/how_to_make_a_local_service_and_bind_to_it_in_android</li>
 * <li>https://code.google.com/p/android/issues/detail?id=6426</li>
 * </ul>
 * about memory leaks.
 */
public final class TermuxActivity extends AppCompatActivity implements ServiceConnection {

    /**
     * The connection to the {@link TermuxService}. Requested in {@link #onCreate(Bundle)} with a call to
     * {@link #bindService(Intent, ServiceConnection, int)}, and obtained and stored in
     * {@link #onServiceConnected(ComponentName, IBinder)}.
     */
    TermuxService mTermuxService;

    /**
     * The {@link TerminalView} shown in  {@link TermuxActivity} that displays the terminal.
     */
    TerminalView mTerminalView;

    /**
     *  The {@link TerminalViewClient} interface implementation to allow for communication between
     *  {@link TerminalView} and {@link TermuxActivity}.
     */
    TermuxTerminalViewClient mTermuxTerminalViewClient;

    /**
     *  The {@link TerminalSessionClient} interface implementation to allow for communication between
     *  {@link TerminalSession} and {@link TermuxActivity}.
     */
    TermuxTerminalSessionActivityClient mTermuxTerminalSessionActivityClient;

    /**
     * Termux app shared preferences manager.
     */
    private TermuxAppSharedPreferences mPreferences;

    /**
     * Termux app SharedProperties loaded from termux.properties
     */
    private TermuxAppSharedProperties mProperties;

    /**
     * The root view of the {@link TermuxActivity}.
     */
    TermuxActivityRootView mTermuxActivityRootView;

    /**
     * The space at the bottom of {@link @mTermuxActivityRootView} of the {@link TermuxActivity}.
     */
    View mTermuxActivityBottomSpaceView;

    /**
     * The terminal extra keys view.
     */
    ExtraKeysView mExtraKeysView;

    /**
     * The client for the {@link #mExtraKeysView}.
     */
    TermuxTerminalExtraKeys mTermuxTerminalExtraKeys;

    /**
     * The termux sessions list controller.
     */
    TermuxSessionsListViewController mTermuxSessionListViewController;

    /**
     * The {@link TermuxActivity} broadcast receiver for various things like terminal style configuration changes.
     */
    private final BroadcastReceiver mTermuxActivityBroadcastReceiver = new TermuxActivityBroadcastReceiver();

    /**
     * The last toast shown, used cancel current toast before showing new in {@link #showToast(String, boolean)}.
     */
    Toast mLastToast;

    /**
     * If between onResume() and onStop(). Note that only one session is in the foreground of the terminal view at the
     * time, so if the session causing a change is not in the foreground it should probably be treated as background.
     */
    private boolean mIsVisible;

    /**
     * If onResume() was called after onCreate().
     */
    private boolean mIsOnResumeAfterOnCreate = false;

    /**
     * If activity was restarted like due to call to {@link #recreate()} after receiving
     * {@link TERMUX_ACTIVITY#ACTION_RELOAD_STYLE}, system dark night mode was changed or activity
     * was killed by android.
     */
    private boolean mIsActivityRecreated = false;

    /**
     * The {@link TermuxActivity} is in an invalid state and must not be run.
     */
    private boolean mIsInvalidState;

    private int mNavBarHeight;

    private float mTerminalToolbarDefaultHeight;


    private static final int CONTEXT_MENU_SELECT_URL_ID = 0;
    private static final int CONTEXT_MENU_SHARE_TRANSCRIPT_ID = 1;
    private static final int CONTEXT_MENU_SHARE_SELECTED_TEXT = 10;
    private static final int CONTEXT_MENU_AUTOFILL_USERNAME = 11;
    private static final int CONTEXT_MENU_AUTOFILL_PASSWORD = 2;
    private static final int CONTEXT_MENU_RESET_TERMINAL_ID = 3;
    private static final int CONTEXT_MENU_KILL_PROCESS_ID = 4;
    private static final int CONTEXT_MENU_STYLING_ID = 5;
    private static final int CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON = 6;
    private static final int CONTEXT_MENU_HELP_ID = 7;
    private static final int CONTEXT_MENU_SETTINGS_ID = 8;
    private static final int CONTEXT_MENU_REPORT_ID = 9;

    private static final String ARG_TERMINAL_TOOLBAR_TEXT_INPUT = "terminal_toolbar_text_input";
    private static final String ARG_ACTIVITY_RECREATED = "activity_recreated";

    private static final String LOG_TAG = "TermuxActivity";

    @Override
    public void onCreate(Bundle savedInstanceState) {
        Logger.logDebug(LOG_TAG, "onCreate");
        mIsOnResumeAfterOnCreate = true;

        if (savedInstanceState != null)
            mIsActivityRecreated = savedInstanceState.getBoolean(ARG_ACTIVITY_RECREATED, false);

        // Delete ReportInfo serialized object files from cache older than 14 days
        ReportActivity.deleteReportInfoFilesOlderThanXDays(this, 14, false);

        // Load Termux app SharedProperties from disk
        mProperties = TermuxAppSharedProperties.getProperties();
        reloadProperties();

        setActivityTheme();

        super.onCreate(savedInstanceState);

        setContentView(R.layout.activity_termux);
        FluxSyncRuntime.attach(this);

        // Load termux shared preferences
        // This will also fail if TermuxConstants.TERMUX_PACKAGE_NAME does not equal applicationId
        mPreferences = TermuxAppSharedPreferences.build(this, true);
        if (mPreferences == null) {
            // An AlertDialog should have shown to kill the app, so we don't continue running activity code
            mIsInvalidState = true;
            return;
        }

        setMargins();

        mTermuxActivityRootView = findViewById(R.id.activity_termux_root_view);
        mTermuxActivityRootView.setActivity(this);
        mTermuxActivityBottomSpaceView = findViewById(R.id.activity_termux_bottom_space_view);
        mTermuxActivityRootView.setOnApplyWindowInsetsListener(new TermuxActivityRootView.WindowInsetsListener());

        View content = findViewById(android.R.id.content);
        content.setOnApplyWindowInsetsListener((v, insets) -> {
            mNavBarHeight = insets.getSystemWindowInsetBottom();
            return insets;
        });

        if (mProperties.isUsingFullScreen()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        }

        setTermuxTerminalViewAndClients();

        setTerminalToolbarView(savedInstanceState);

        setSettingsButtonView();

        setNewSessionButtonView();

        setToggleKeyboardView();

        registerForContextMenu(mTerminalView);

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        try {
            // Start the {@link TermuxService} and make it run regardless of who is bound to it
            Intent serviceIntent = new Intent(this, TermuxService.class);
            startService(serviceIntent);

            // Attempt to bind to the service, this will call the {@link #onServiceConnected(ComponentName, IBinder)}
            // callback if it succeeds.
            if (!bindService(serviceIntent, this, 0))
                throw new RuntimeException("bindService() failed");
        } catch (Exception e) {
            Logger.logStackTraceWithMessage(LOG_TAG,"TermuxActivity failed to start TermuxService", e);
            Logger.showToast(this,
                getString(e.getMessage() != null && e.getMessage().contains("app is in background") ?
                    R.string.error_termux_service_start_failed_bg : R.string.error_termux_service_start_failed_general),
                true);
            mIsInvalidState = true;
            return;
        }

        // Send the {@link TermuxConstants#BROADCAST_TERMUX_OPENED} broadcast to notify apps that Termux
        // app has been opened.
        TermuxUtils.sendTermuxOpenedBroadcast(this);
    }

    @Override
    public void onStart() {
        super.onStart();

        Logger.logDebug(LOG_TAG, "onStart");

        if (mIsInvalidState) return;

        mIsVisible = true;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStart();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStart();

        if (mPreferences.isTerminalMarginAdjustmentEnabled())
            addTermuxActivityRootViewGlobalLayoutListener();

        registerTermuxActivityBroadcastReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();
        if (com.termux.BuildConfig.FLUX_SELF_UPDATE) {
            if (fluxUpdateUi == null) fluxUpdateUi = new FluxUpdateUi(this);
            fluxUpdateUi.onResume();
        }
        fluxGuardHandler.removeCallbacks(fluxGuardRefresh);
        fluxGuardHandler.post(fluxGuardRefresh);

        Logger.logVerbose(LOG_TAG, "onResume");

        if (mIsInvalidState) return;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onResume();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onResume();

        // Check if a crash happened on last run of the app or if a plugin crashed and show a
        // notification with the crash details if it did
        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(this, LOG_TAG);

        mIsOnResumeAfterOnCreate = false;
    }

    @Override
    protected void onStop() {
        fluxGuardHandler.removeCallbacks(fluxGuardRefresh);
        super.onStop();

        Logger.logDebug(LOG_TAG, "onStop");

        if (mIsInvalidState) return;

        mIsVisible = false;

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onStop();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onStop();

        removeTermuxActivityRootViewGlobalLayoutListener();

        unregisterTermuxActivityBroadcastReceiver();
        getDrawer().closeDrawers();
    }

    @Override
    public void onDestroy() {
        FluxSyncRuntime.detach(this);
        FluxCodexUi.destroyFor(this);
        FluxNavigationStack.exit(this);
        if (fluxUpdateUi != null) { fluxUpdateUi.destroy(); fluxUpdateUi = null; }
        if(fluxSplitWorkspace!=null){fluxSplitWorkspace.close();fluxSplitWorkspace=null;}
        if(fluxSftpBrowser!=null)fluxSftpBrowser.destroyBrowser();
        super.onDestroy();

        Logger.logDebug(LOG_TAG, "onDestroy");

        if (mIsInvalidState) return;

        if (mTermuxService != null) {
            // Do not leave service and session clients with references to activity.
            mTermuxService.unsetTermuxTerminalSessionClient();
            mTermuxService = null;
        }

        try {
            unbindService(this);
        } catch (Exception e) {
            // ignore.
        }
    }

    @Override
    public void onSaveInstanceState(@NonNull Bundle savedInstanceState) {
        Logger.logVerbose(LOG_TAG, "onSaveInstanceState");

        super.onSaveInstanceState(savedInstanceState);
        saveTerminalToolbarTextInput(savedInstanceState);
        savedInstanceState.putBoolean(ARG_ACTIVITY_RECREATED, true);
    }





    /**
     * Part of the {@link ServiceConnection} interface. The service is bound with
     * {@link #bindService(Intent, ServiceConnection, int)} in {@link #onCreate(Bundle)} which will cause a call to this
     * callback method.
     */
    @Override
    public void onServiceConnected(ComponentName componentName, IBinder service) {
        Logger.logDebug(LOG_TAG, "onServiceConnected");

        mTermuxService = ((TermuxService.LocalBinder) service).service;

        setTermuxSessionsListView();

        final Intent intent = getIntent();
        setIntent(null);

        if (mTermuxService.isTermuxSessionsEmpty()) {
            if (mIsVisible) {
                TermuxInstaller.setupBootstrapIfNeeded(TermuxActivity.this, () -> {
                    if (mTermuxService == null) return; // Activity might have been destroyed.
                    try {
                        boolean launchFailsafe = false;
                        if (intent != null && intent.getExtras() != null) {
                            launchFailsafe = intent.getExtras().getBoolean(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                        }
                        mTermuxTerminalSessionActivityClient.addNewSession(launchFailsafe, null);
                        if(!launchFailsafe) FluxPackageMigration.maybeOffer(TermuxActivity.this);
                    } catch (WindowManager.BadTokenException e) {
                        // Activity finished - ignore.
                    }
                });
            } else {
                // The service connected while not in foreground - just bail out.
                finishActivityIfNotFinishing();
            }
        } else {
            // If termux was started from launcher "New session" shortcut and activity is recreated,
            // then the original intent will be re-delivered, resulting in a new session being re-added
            // each time.
            if (!mIsActivityRecreated && intent != null && Intent.ACTION_RUN.equals(intent.getAction())) {
                // Android 7.1 app shortcut from res/xml/shortcuts.xml.
                boolean isFailSafe = intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_FAILSAFE_SESSION, false);
                mTermuxTerminalSessionActivityClient.addNewSession(isFailSafe, null);
            } else {
                mTermuxTerminalSessionActivityClient.setCurrentSession(mTermuxTerminalSessionActivityClient.getCurrentStoredSessionOrLast());
            }
        }

        // Update the {@link TerminalSession} and {@link TerminalEmulator} clients.
        mTermuxService.setTermuxTerminalSessionClient(mTermuxTerminalSessionActivityClient);
        routeFluxNotification(intent);
    }

    private void routeFluxNotification(Intent intent){
        String handle=FluxNotifications.requestedSession(intent);
        if(handle==null||mTermuxService==null)return;
        for(int i=0;i<mTermuxService.getTermuxSessionsSize();i++){
            if(mTermuxService.getTermuxSession(i)==null)continue;
            com.termux.terminal.TerminalSession session=mTermuxService.getTermuxSession(i).getTerminalSession();
            if(session!=null&&handle.equals(session.mHandle)){mTermuxTerminalSessionActivityClient.setCurrentSession(session);return;}
        }
        showToast("Terminal session unavailable",true);
    }
    @Override
    protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);
        if(FluxNotifications.requestedSession(intent)==null)return;
        if(mTermuxService==null)setIntent(intent);else routeFluxNotification(intent);
    }

    @Override
    public void onServiceDisconnected(ComponentName name) {
        Logger.logDebug(LOG_TAG, "onServiceDisconnected");

        // Respect being stopped from the {@link TermuxService} notification action.
        finishActivityIfNotFinishing();
    }






    private void reloadProperties() {
        mProperties.loadTermuxPropertiesFromDisk();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadProperties();
    }



    private void setActivityTheme() {
        // Update NightMode.APP_NIGHT_MODE
        TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());

        // Set activity night mode. If NightMode.SYSTEM is set, then android will automatically
        // trigger recreation of activity when uiMode/dark mode configuration is changed so that
        // day or night theme takes affect.
        AppCompatActivityUtils.setNightMode(this, NightMode.getAppNightMode().getName(), true);
    }

    private void setMargins() {
        RelativeLayout relativeLayout = findViewById(R.id.activity_termux_root_relative_layout);
        int marginHorizontal = mProperties.getTerminalMarginHorizontal();
        int marginVertical = mProperties.getTerminalMarginVertical();
        ViewUtils.setLayoutMarginsInDp(relativeLayout, marginHorizontal, marginVertical, marginHorizontal, marginVertical);
    }



    public void addTermuxActivityRootViewGlobalLayoutListener() {
        getTermuxActivityRootView().getViewTreeObserver().addOnGlobalLayoutListener(getTermuxActivityRootView());
    }

    public void removeTermuxActivityRootViewGlobalLayoutListener() {
        if (getTermuxActivityRootView() != null)
            getTermuxActivityRootView().getViewTreeObserver().removeOnGlobalLayoutListener(getTermuxActivityRootView());
    }



    private void setTermuxTerminalViewAndClients() {
        // Set termux terminal view and session clients
        mTermuxTerminalSessionActivityClient = new TermuxTerminalSessionActivityClient(this);
        mTermuxTerminalViewClient = new TermuxTerminalViewClient(this, mTermuxTerminalSessionActivityClient);

        // Set termux terminal view
        mTerminalView = findViewById(R.id.terminal_view);
        mTerminalView.setTerminalViewClient(mTermuxTerminalViewClient);

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onCreate();

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onCreate();
    }

    private void setTermuxSessionsListView() {
        ListView termuxSessionsListView = findViewById(R.id.terminal_sessions_list);
        mTermuxSessionListViewController = new TermuxSessionsListViewController(this, mTermuxService.getTermuxSessions());
        termuxSessionsListView.setAdapter(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemClickListener(mTermuxSessionListViewController);
        termuxSessionsListView.setOnItemLongClickListener(mTermuxSessionListViewController);
    }



    private void setTerminalToolbarView(Bundle savedInstanceState) {
        mTermuxTerminalExtraKeys = new TermuxTerminalExtraKeys(this, mTerminalView,
            mTermuxTerminalViewClient, mTermuxTerminalSessionActivityClient);

        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (mPreferences.shouldShowTerminalToolbar()) terminalToolbarViewPager.setVisibility(View.VISIBLE);

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        mTerminalToolbarDefaultHeight = layoutParams.height;

        setTerminalToolbarHeight();

        String savedTextInput = null;
        if (savedInstanceState != null)
            savedTextInput = savedInstanceState.getString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT);

        terminalToolbarViewPager.setAdapter(new TerminalToolbarViewPager.PageAdapter(this, savedTextInput));
        terminalToolbarViewPager.addOnPageChangeListener(new TerminalToolbarViewPager.OnPageChangeListener(this, terminalToolbarViewPager));
    }

    private void setTerminalToolbarHeight() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        ViewGroup.LayoutParams layoutParams = terminalToolbarViewPager.getLayoutParams();
        layoutParams.height = Math.round(mTerminalToolbarDefaultHeight *
            (mTermuxTerminalExtraKeys.getExtraKeysInfo() == null ? 0 : mTermuxTerminalExtraKeys.getExtraKeysInfo().getMatrix().length) *
            mProperties.getTerminalToolbarHeightScaleFactor());
        terminalToolbarViewPager.setLayoutParams(layoutParams);
    }

    void fluxReloadKeyboard(){
        if(mTermuxTerminalExtraKeys==null)return;
        mTermuxTerminalExtraKeys.reloadFluxLayout();
        if(mExtraKeysView!=null)mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(),mTerminalToolbarDefaultHeight);
        setTerminalToolbarHeight();
    }

    public void toggleTerminalToolbar() {
        final ViewPager terminalToolbarViewPager = getTerminalToolbarViewPager();
        if (terminalToolbarViewPager == null) return;

        final boolean showNow = mPreferences.toogleShowTerminalToolbar();
        Logger.showToast(this, (showNow ? getString(R.string.msg_enabling_terminal_toolbar) : getString(R.string.msg_disabling_terminal_toolbar)), true);
        terminalToolbarViewPager.setVisibility(showNow ? View.VISIBLE : View.GONE);
        if (showNow && isTerminalToolbarTextInputViewSelected()) {
            // Focus the text input view if just revealed.
            findViewById(R.id.terminal_toolbar_text_input).requestFocus();
        }
    }

    private void saveTerminalToolbarTextInput(Bundle savedInstanceState) {
        if (savedInstanceState == null) return;

        final EditText textInputView = findViewById(R.id.terminal_toolbar_text_input);
        if (textInputView != null) {
            String textInput = textInputView.getText().toString();
            if (!textInput.isEmpty()) savedInstanceState.putString(ARG_TERMINAL_TOOLBAR_TEXT_INPUT, textInput);
        }
    }



    private void setSettingsButtonView() {
        ImageButton settingsButton = findViewById(R.id.settings_button);
        settingsButton.setOnClickListener(v -> {
            ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
        });
    }

    private void setNewSessionButtonView() {
        View newSessionButton = findViewById(R.id.new_session_button);
        findViewById(R.id.flux_ssh_servers).setOnClickListener(v -> {getDrawer().closeDrawers(); new FluxSshProfiles(this).show();});
        findViewById(R.id.flux_home_top).setOnClickListener(v->{getDrawer().closeDrawers();new FluxHome(this).show();});
        android.widget.TextView commandLibrary=findViewById(R.id.flux_command_library);commandLibrary.setText(java.util.Locale.getDefault().getLanguage().equals("ru")?"Мои команды":"My commands");commandLibrary.setOnClickListener(v->{getDrawer().closeDrawers();new FluxCommandLibrary(this).show();});
        findViewById(R.id.flux_rename_active).setOnClickListener(v->{TerminalSession session=getCurrentSession();getDrawer().closeDrawers();if(session!=null&&mTermuxTerminalSessionActivityClient!=null)mTermuxTerminalSessionActivityClient.renameSession(session);});
        findViewById(R.id.flux_home).setOnClickListener(v -> {getDrawer().closeDrawers(); new FluxHome(this).show();});
        findViewById(R.id.flux_guard).setOnClickListener(v -> {
            if (mTermuxService == null) return;
            mTermuxService.toggleConnectionGuard();
            refreshFluxGuard();
        });
        refreshFluxGuard();
        findViewById(R.id.flux_menu).setOnClickListener(v -> getDrawer().openDrawer(androidx.core.view.GravityCompat.START));
        FluxDrawerUi.install(this);
        findViewById(R.id.flux_new_session).setOnClickListener(v -> newSessionButton.performClick());
        findViewById(R.id.flux_new_session).setOnLongClickListener(v -> newSessionButton.performLongClick());
        findViewById(R.id.flux_settings).setOnClickListener(v -> findViewById(R.id.settings_button).performClick());
        findViewById(R.id.flux_tools_keyboard).setOnClickListener(v->findViewById(R.id.toggle_keyboard_button).performClick());
        findViewById(R.id.flux_tools_paste).setOnClickListener(v->{if(mTermuxTerminalViewClient!=null&&getCurrentSession()!=null&&getCurrentSession().isRunning())mTermuxTerminalViewClient.doPaste();});
        findViewById(R.id.flux_tools_smaller).setOnClickListener(v->{if(mTermuxTerminalViewClient!=null)mTermuxTerminalViewClient.changeFontSize(false);});
        findViewById(R.id.flux_tools_larger).setOnClickListener(v->{if(mTermuxTerminalViewClient!=null)mTermuxTerminalViewClient.changeFontSize(true);});
        findViewById(R.id.flux_tools_fullscreen).setOnClickListener(v->fluxSetFullscreen(!fluxFullscreen));
        findViewById(R.id.flux_tools_search).setOnClickListener(v->FluxTerminalSearchPanel.show(this,mTerminalView));
        findViewById(R.id.flux_tools_search).setOnLongClickListener(v->{fluxShowSplitWorkspace();return true;});
        findViewById(R.id.flux_ssh_reconnect).setOnClickListener(v->new FluxSshProfiles(this).reconnectFinished(getCurrentSession()));
        findViewById(R.id.flux_tools_paste).setOnLongClickListener(v->{new FluxCommandLibrary(this).show();return true;});
        findViewById(R.id.flux_tools_keyboard).setOnLongClickListener(v->{new FluxKeyboardEditor(this).show();return true;});
        newSessionButton.setOnClickListener(v -> mTermuxTerminalSessionActivityClient.addNewSession(false, null));
        newSessionButton.setOnLongClickListener(v -> {
            TextInputDialogUtils.textInput(TermuxActivity.this, R.string.title_create_named_session, null,
                R.string.action_create_named_session_confirm, text -> mTermuxTerminalSessionActivityClient.addNewSession(false, text),
                R.string.action_new_session_failsafe, text -> mTermuxTerminalSessionActivityClient.addNewSession(true, text),
                -1, null, null);
            return true;
        });
    }

    private void setToggleKeyboardView() {
        findViewById(R.id.toggle_keyboard_button).setOnClickListener(v -> {
            mTermuxTerminalViewClient.onToggleSoftKeyboardRequest();
            getDrawer().closeDrawers();
        });

        findViewById(R.id.toggle_keyboard_button).setOnLongClickListener(v -> {
            toggleTerminalToolbar();
            return true;
        });
    }





    // Intentional custom back handling: fullscreen, drawer, then explicit finish.
    @SuppressLint({"RtlHardcoded", "MissingSuperCall"})
    @Override
    public void onBackPressed() {
        if(fluxFullscreen){fluxSetFullscreen(false);return;}
        if (getDrawer().isDrawerOpen(Gravity.LEFT)) {
            getDrawer().closeDrawers();
        } else {
            finishActivityIfNotFinishing();
        }
    }

    public void finishActivityIfNotFinishing() {
        // prevent duplicate calls to finish() if called from multiple places
        if (!TermuxActivity.this.isFinishing()) {
            finish();
        }
    }

    /** Show a toast and dismiss the last one if still visible. */
    public void showToast(String text, boolean longDuration) {
        if (text == null || text.isEmpty()) return;
        if (mLastToast != null) mLastToast.cancel();
        mLastToast = Toast.makeText(TermuxActivity.this, text, longDuration ? Toast.LENGTH_LONG : Toast.LENGTH_SHORT);
        mLastToast.setGravity(Gravity.TOP, 0, 0);
        mLastToast.show();
    }



    @Override
    public void onCreateContextMenu(ContextMenu menu, View v, ContextMenuInfo menuInfo) {
        TerminalSession currentSession = getCurrentSession();
        if (currentSession == null) return;

        boolean autoFillEnabled = mTerminalView.isAutoFillEnabled();

        menu.add(Menu.NONE, android.view.View.generateViewId(), Menu.NONE, java.util.Locale.getDefault().getLanguage().equals("ru")?"Поиск по терминалу":"Search terminal").setOnMenuItemClickListener(item->{FluxTerminalSearchPanel.show(this,mTerminalView);return true;});
        menu.add(Menu.NONE, CONTEXT_MENU_SELECT_URL_ID, Menu.NONE, R.string.action_select_url);
        menu.add(Menu.NONE, CONTEXT_MENU_SHARE_TRANSCRIPT_ID, Menu.NONE, R.string.action_share_transcript);
        if (!DataUtils.isNullOrEmpty(mTerminalView.getStoredSelectedText()))
            menu.add(Menu.NONE, CONTEXT_MENU_SHARE_SELECTED_TEXT, Menu.NONE, R.string.action_share_selected_text);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_USERNAME, Menu.NONE, R.string.action_autofill_username);
        if (autoFillEnabled)
            menu.add(Menu.NONE, CONTEXT_MENU_AUTOFILL_PASSWORD, Menu.NONE, R.string.action_autofill_password);
        menu.add(Menu.NONE, CONTEXT_MENU_RESET_TERMINAL_ID, Menu.NONE, R.string.action_reset_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_KILL_PROCESS_ID, Menu.NONE, getResources().getString(R.string.action_kill_process, getCurrentSession().getPid())).setEnabled(currentSession.isRunning());
        menu.add(Menu.NONE, CONTEXT_MENU_STYLING_ID, Menu.NONE, R.string.action_style_terminal);
        menu.add(Menu.NONE, CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON, Menu.NONE, R.string.action_toggle_keep_screen_on).setCheckable(true).setChecked(mPreferences.shouldKeepScreenOn());
        menu.add(Menu.NONE, CONTEXT_MENU_HELP_ID, Menu.NONE, R.string.action_open_help);
        menu.add(Menu.NONE, CONTEXT_MENU_SETTINGS_ID, Menu.NONE, R.string.action_open_settings);
        menu.add(Menu.NONE, CONTEXT_MENU_REPORT_ID, Menu.NONE, R.string.action_report_issue);
        // FLUX_UPDATE_MENU
        if (com.termux.BuildConfig.FLUX_SELF_UPDATE) menu.add(0, android.view.View.generateViewId(), 0, getString(R.string.flux_update_menu)).setOnMenuItemClickListener(item -> { showFluxUpdateSettings(); return true; });
    }

    /** Hook system menu to show context menu instead. */
    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        mTerminalView.showContextMenu();
        return false;
    }

    @Override
    public boolean onContextItemSelected(MenuItem item) {
        TerminalSession session = getCurrentSession();

        switch (item.getItemId()) {
            case CONTEXT_MENU_SELECT_URL_ID:
                mTermuxTerminalViewClient.showUrlSelection();
                return true;
            case CONTEXT_MENU_SHARE_TRANSCRIPT_ID:
                mTermuxTerminalViewClient.shareSessionTranscript();
                return true;
            case CONTEXT_MENU_SHARE_SELECTED_TEXT:
                mTermuxTerminalViewClient.shareSelectedText();
                return true;
            case CONTEXT_MENU_AUTOFILL_USERNAME:
                mTerminalView.requestAutoFillUsername();
                return true;
            case CONTEXT_MENU_AUTOFILL_PASSWORD:
                mTerminalView.requestAutoFillPassword();
                return true;
            case CONTEXT_MENU_RESET_TERMINAL_ID:
                onResetTerminalSession(session);
                return true;
            case CONTEXT_MENU_KILL_PROCESS_ID:
                showKillSessionDialog(session);
                return true;
            case CONTEXT_MENU_STYLING_ID:
                showStylingDialog();
                return true;
            case CONTEXT_MENU_TOGGLE_KEEP_SCREEN_ON:
                toggleKeepScreenOn();
                return true;
            case CONTEXT_MENU_HELP_ID:
                ActivityUtils.startActivity(this, new Intent(this, HelpActivity.class));
                return true;
            case CONTEXT_MENU_SETTINGS_ID:
                ActivityUtils.startActivity(this, new Intent(this, SettingsActivity.class));
                return true;
            case CONTEXT_MENU_REPORT_ID:
                mTermuxTerminalViewClient.reportIssueFromTranscript();
                return true;
            default:
                return super.onContextItemSelected(item);
        }
    }

    @Override
    public void onContextMenuClosed(Menu menu) {
        super.onContextMenuClosed(menu);
        // onContextMenuClosed() is triggered twice if back button is pressed to dismiss instead of tap for some reason
        mTerminalView.onContextMenuClosed(menu);
    }

    private void showKillSessionDialog(TerminalSession session) {
        if (session == null) return;

        final AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setIcon(android.R.drawable.ic_dialog_alert);
        b.setMessage(R.string.title_confirm_kill_process);
        b.setPositiveButton(android.R.string.yes, (dialog, id) -> {
            dialog.dismiss();
            session.finishIfRunning();
        });
        b.setNegativeButton(android.R.string.no, null);
        b.show();
    }

    private void onResetTerminalSession(TerminalSession session) {
        if (session != null) {
            session.reset();
            showToast(getResources().getString(R.string.msg_terminal_reset), true);

            if (mTermuxTerminalSessionActivityClient != null)
                mTermuxTerminalSessionActivityClient.onResetTerminalSession();
        }
    }

    private void showStylingDialog() {
        Intent stylingIntent = new Intent();
        stylingIntent.setClassName(TermuxConstants.TERMUX_STYLING_PACKAGE_NAME, TermuxConstants.TERMUX_STYLING_APP.TERMUX_STYLING_ACTIVITY_NAME);
        try {
            startActivity(stylingIntent);
        } catch (ActivityNotFoundException | IllegalArgumentException e) {
            // The startActivity() call is not documented to throw IllegalArgumentException.
            // However, crash reporting shows that it sometimes does, so catch it here.
            new AlertDialog.Builder(this).setMessage(getString(R.string.error_styling_not_installed))
                .setPositiveButton(R.string.action_styling_install,
                    (dialog, which) -> ActivityUtils.startActivity(this, new Intent(Intent.ACTION_VIEW, Uri.parse(TermuxConstants.TERMUX_STYLING_FDROID_PACKAGE_URL))))
                .setNegativeButton(android.R.string.cancel, null).show();
        }
    }
    boolean fluxSettingsScreenOn(){return mTerminalView!=null&&mTerminalView.getKeepScreenOn();}
    void fluxSettingsSetScreenOn(boolean value){if(mTerminalView!=null&&fluxSettingsScreenOn()!=value)toggleKeepScreenOn();}
    int fluxSettingsFontSize(){return mPreferences==null?0:mPreferences.getFontSize();}
    void fluxSettingsFont(boolean larger){if(mTermuxTerminalViewClient!=null){mTermuxTerminalViewClient.changeFontSize(larger);FluxSyncStore.noteLocalFontChanged(this);}}
    void fluxSyncRefreshFont(){if(mPreferences!=null&&getTerminalView()!=null)getTerminalView().setTextSize(mPreferences.getFontSize());}
    void fluxSettingsFullscreen(){fluxSetFullscreen(!fluxFullscreen);}

    private void toggleKeepScreenOn() {
        if (mTerminalView.getKeepScreenOn()) {
            mTerminalView.setKeepScreenOn(false);
            mPreferences.setKeepScreenOn(false);
        } else {
            mTerminalView.setKeepScreenOn(true);
            mPreferences.setKeepScreenOn(true);
        }
    }



    /**
     * For processes to access primary external storage (/sdcard, /storage/emulated/0, ~/storage/shared),
     * termux needs to be granted legacy WRITE_EXTERNAL_STORAGE or MANAGE_EXTERNAL_STORAGE permissions
     * if targeting targetSdkVersion 30 (android 11) and running on sdk 30 (android 11) and higher.
     */
    public void requestStoragePermission(boolean isPermissionCallback) {
        new Thread() {
            @Override
            public void run() {
                // Do not ask for permission again
                int requestCode = isPermissionCallback ? -1 : PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION;

                // If permission is granted, then also setup storage symlinks.
                if(PermissionUtils.checkAndRequestLegacyOrManageExternalStoragePermission(
                    TermuxActivity.this, requestCode, !isPermissionCallback)) {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_granted_on_request));

                    TermuxInstaller.setupStorageSymlinks(TermuxActivity.this);
                } else {
                    if (isPermissionCallback)
                        Logger.logInfoAndShowToast(TermuxActivity.this, LOG_TAG,
                            getString(com.termux.shared.R.string.msg_storage_permission_not_granted_on_request));
                }
            }
        }.start();
    }

    FluxSftpBrowser fluxSftpBrowser;

    @Override
    protected void onActivityResult(int requestCode, int resultCode, @Nullable Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if(requestCode==FluxSftpBrowser.REQUEST_IMPORT||requestCode==FluxSftpBrowser.REQUEST_EXPORT){if(fluxSftpBrowser!=null)fluxSftpBrowser.documentResult(requestCode,resultCode,data);return;}
        if(requestCode==FluxSshKeyImport.REQUEST){FluxSshKeyImport.result(this,resultCode,data);return;}
        if(requestCode==FluxRemoteUi.REQUEST_UPLOAD){FluxRemoteUi.onUploadResult(this,resultCode,data);return;}
        Logger.logVerbose(LOG_TAG, "onActivityResult: requestCode: " + requestCode + ", resultCode: "  + resultCode + ", data: "  + IntentUtils.getIntentString(data));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        Logger.logVerbose(LOG_TAG, "onRequestPermissionsResult: requestCode: " + requestCode + ", permissions: "  + Arrays.toString(permissions) + ", grantResults: "  + Arrays.toString(grantResults));
        if (requestCode == PermissionUtils.REQUEST_GRANT_STORAGE_PERMISSION) {
            requestStoragePermission(true);
        }
    }



    public int getNavBarHeight() {
        return mNavBarHeight;
    }

    public TermuxActivityRootView getTermuxActivityRootView() {
        return mTermuxActivityRootView;
    }

    public View getTermuxActivityBottomSpaceView() {
        return mTermuxActivityBottomSpaceView;
    }

    public ExtraKeysView getExtraKeysView() {
        return mExtraKeysView;
    }

    public TermuxTerminalExtraKeys getTermuxTerminalExtraKeys() {
        return mTermuxTerminalExtraKeys;
    }

    public void setExtraKeysView(ExtraKeysView extraKeysView) {
        mExtraKeysView = extraKeysView;
    }

    public DrawerLayout getDrawer() {
        return (DrawerLayout) findViewById(R.id.drawer_layout);
    }


    public ViewPager getTerminalToolbarViewPager() {
        return (ViewPager) findViewById(R.id.terminal_toolbar_view_pager);
    }

    public float getTerminalToolbarDefaultHeight() {
        return mTerminalToolbarDefaultHeight;
    }

    public boolean isTerminalViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 0;
    }

    public boolean isTerminalToolbarTextInputViewSelected() {
        return getTerminalToolbarViewPager().getCurrentItem() == 1;
    }


    private final android.os.Handler fluxGuardHandler = new android.os.Handler(android.os.Looper.getMainLooper());

    private final Runnable fluxGuardRefresh = new Runnable() {
        @Override public void run() {
            refreshFluxGuard();
            refreshFluxSshStatus();
            refreshFluxTabIndicators();
            fluxGuardHandler.postDelayed(this, 1000);
        }
    };

    private void refreshFluxGuard() {
        android.widget.ImageButton button = findViewById(R.id.flux_guard);
        if (button == null) return;
        TermuxService service = mTermuxService;
        boolean enabled = service != null && service.isConnectionGuardEnabled();
        button.setEnabled(service != null);
        button.setSelected(enabled);
        button.setColorFilter(enabled ? 0xFF34D399 : 0xFF94A3B8);
        button.setAlpha(service == null ? 0.5f : 1f);
        String description = service == null ? "Connection Guard unavailable" : enabled ? "Disable Connection Guard: " + service.getConnectionGuardStatus() : "Enable Connection Guard";
        if (!android.text.TextUtils.equals(button.getContentDescription(), description)) button.setContentDescription(description);
    }

    public void refreshFluxSshStatus() {
        FluxSshStatus.prune(mTermuxService);
        android.widget.TextView view=findViewById(R.id.flux_ssh_status);
        if(view!=null) FluxSshStatus.render(view,mTermuxService==null?null:getCurrentSession());
    }

    private TerminalSession fluxLastVisibleSession;
    private String fluxTr(String ru,String en){return java.util.Locale.getDefault().getLanguage().equals("ru")?ru:en;}
    private void fluxCloseSession(TerminalSession session){
        if(mTermuxService==null||mTermuxTerminalSessionActivityClient==null||mTermuxService.getTermuxSessionForTerminalSession(session)==null)return;
        if(!session.isRunning()){mTermuxTerminalSessionActivityClient.removeFinishedSession(session);return;}
        new androidx.appcompat.app.AlertDialog.Builder(this,R.style.FluxShell_Dialog)
            .setTitle(fluxTr("Закрыть сессию?","Close session?"))
            .setMessage(fluxTr("Работающая программа или SSH-подключение будет завершено.","The running program or SSH connection will end."))
            .setNegativeButton(android.R.string.cancel,null)
            .setPositiveButton(fluxTr("Закрыть",getString(R.string.flux_update_close)),(d,w)->{
                if(mTermuxService==null||mTermuxTerminalSessionActivityClient==null||mTermuxService.getTermuxSessionForTerminalSession(session)==null)return;
                if(session.isRunning())session.finishIfRunning();else mTermuxTerminalSessionActivityClient.removeFinishedSession(session);
            }).show();
    }

    private FluxSplitWorkspace fluxSplitWorkspace;
    void fluxShowSplitWorkspace(){
        if(fluxSplitWorkspace==null)fluxSplitWorkspace=new FluxSplitWorkspace(this,mTermuxTerminalViewClient);
        fluxSplitWorkspace.showMenu();
    }
    public void fluxBeforeSessionSwitch(TerminalSession session){if(fluxSplitWorkspace!=null)fluxSplitWorkspace.beforeSwitch(session);}
    public void fluxAfterSessionSwitch(){if(fluxSplitWorkspace!=null)fluxSplitWorkspace.afterSwitch();}
    public void fluxUpdateSecondary(TerminalSession session){if(fluxSplitWorkspace!=null)fluxSplitWorkspace.update(session);}
    private void refreshFluxTabIndicators(){
        if(fluxSplitWorkspace!=null)fluxSplitWorkspace.refresh();
        android.widget.TextView reconnect=findViewById(R.id.flux_ssh_reconnect);
        if(reconnect!=null){reconnect.setText(fluxTr("Переподключиться","Reconnect"));reconnect.setVisibility(FluxSshStatus.reconnectProfile(getCurrentSession())!=null?android.view.View.VISIBLE:android.view.View.GONE);}
        android.widget.LinearLayout tabs=findViewById(R.id.flux_tabs);
        if(tabs==null)return;
        float density=getResources().getDisplayMetrics().density;
        for(int i=0;i<tabs.getChildCount();i++){
            android.view.View v=tabs.getChildAt(i);
            if(!(v instanceof android.widget.LinearLayout)||!(v.getTag() instanceof TerminalSession))continue;
            android.view.View child=((android.widget.LinearLayout)v).getChildAt(0);
            if(!(child instanceof android.widget.TextView))continue;
            android.widget.TextView label=(android.widget.TextView)child;
            int color=FluxSshStatus.tabColor((TerminalSession)v.getTag());
            if(Integer.valueOf(color).equals(label.getTag()))continue;
            android.graphics.drawable.GradientDrawable dot=new android.graphics.drawable.GradientDrawable();dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);dot.setColor(color);
            int size=Math.round(7*density);dot.setBounds(0,0,size,size);
            label.setCompoundDrawablePadding(Math.round(6*density));label.setCompoundDrawablesRelative(dot,null,null,null);label.setTag(Integer.valueOf(color));
        }
    }

    private boolean fluxFullscreen=false;
    private boolean fluxPreviousWindowFullscreen=false;
    private int fluxPreviousSystemUi=0;
    private void fluxSetFullscreen(boolean enabled){
        if(enabled==fluxFullscreen)return;
        android.view.View decor=getWindow().getDecorView();
        if(enabled){
            fluxPreviousSystemUi=decor.getSystemUiVisibility();
            fluxPreviousWindowFullscreen=(getWindow().getAttributes().flags&android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN)!=0;
            getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decor.setSystemUiVisibility(fluxPreviousSystemUi|android.view.View.SYSTEM_UI_FLAG_FULLSCREEN|android.view.View.SYSTEM_UI_FLAG_HIDE_NAVIGATION|android.view.View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }else{
            if(!fluxPreviousWindowFullscreen)getWindow().clearFlags(android.view.WindowManager.LayoutParams.FLAG_FULLSCREEN);
            decor.setSystemUiVisibility(fluxPreviousSystemUi);
        }
        fluxFullscreen=enabled;
        android.widget.ImageButton button=findViewById(R.id.flux_tools_fullscreen);
        if(button!=null){button.setImageResource(enabled?R.drawable.ic_flux_tools_collapse:R.drawable.ic_flux_tools_expand);button.setContentDescription(getString(enabled?R.string.flux_tools_exit_fullscreen:R.string.flux_tools_fullscreen));button.setSelected(enabled);}
    }

    public void refreshFluxTabs(){
        if(android.os.Looper.myLooper()!=android.os.Looper.getMainLooper()){runOnUiThread(this::refreshFluxTabs);return;}
        refreshFluxSshStatus();
        android.widget.LinearLayout tabs=findViewById(R.id.flux_tabs);
        if(tabs==null)return;
        if(mTermuxService==null||mTermuxTerminalSessionActivityClient==null){tabs.removeAllViews();fluxLastVisibleSession=null;return;}
        java.util.ArrayList<TerminalSession> sessions=new java.util.ArrayList<>();
        java.util.ArrayList<String> labels=new java.util.ArrayList<>();
        TerminalSession activeSession=getCurrentSession();
        for(int i=0;i<mTermuxService.getTermuxSessionsSize();i++){
            if(mTermuxService.getTermuxSession(i)==null)continue;
            TerminalSession session=mTermuxService.getTermuxSession(i).getTerminalSession();
            if(session==null)continue;
            sessions.add(session);
            String name=session.mSessionName;
            labels.add((i+1)+" · "+(name==null||name.isEmpty()?fluxTr("Терминал","Terminal"):name));
        }
        boolean unchanged=tabs.getChildCount()==sessions.size();
        if(unchanged)for(int i=0;i<sessions.size();i++){
            android.view.View child=tabs.getChildAt(i);
            if(!(child instanceof android.widget.LinearLayout)||child.getTag()!=sessions.get(i)||child.isSelected()!=(sessions.get(i)==activeSession)||!android.text.TextUtils.equals(((android.widget.TextView)((android.widget.LinearLayout)child).getChildAt(0)).getText(),labels.get(i))){unchanged=false;break;}
        }
        if(!unchanged)tabs.removeAllViews();
        float density=getResources().getDisplayMetrics().density;
        android.view.View selected=null;
        for(int i=0;i<sessions.size();i++){
            final TerminalSession session=sessions.get(i);
            boolean active=session==activeSession;
            if(unchanged){if(active)selected=tabs.getChildAt(i);continue;}
            android.widget.LinearLayout item=new android.widget.LinearLayout(this);
            item.setOrientation(android.widget.LinearLayout.HORIZONTAL);
            item.setGravity(android.view.Gravity.CENTER_VERTICAL);
            item.setTag(session);item.setSelected(active);
            android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
            bg.setColor(active?0xFF22382F:0xFF19232F);bg.setCornerRadius(11*density);bg.setStroke(Math.max(1,Math.round(density)),active?0xFF34D399:0xFF263241);item.setBackground(bg);
            android.widget.TextView label=new android.widget.TextView(this);
            label.setText(labels.get(i));label.setTextSize(13);label.setSingleLine(true);label.setEllipsize(android.text.TextUtils.TruncateAt.END);label.setMaxWidth(Math.round(112*density));
            label.setTextColor(active?0xFF34D399:0xFFE2E8F0);label.setGravity(android.view.Gravity.CENTER_VERTICAL);label.setPadding(Math.round(10*density),0,0,0);label.setFocusable(true);
            item.addView(label,new android.widget.LinearLayout.LayoutParams(-2,-1));
            label.setOnClickListener(v->{if(mTermuxService!=null&&mTermuxTerminalSessionActivityClient!=null&&mTermuxService.getTermuxSessionForTerminalSession(session)!=null)mTermuxTerminalSessionActivityClient.setCurrentSession(session);});
            android.widget.ImageButton close=new android.widget.ImageButton(this);
            close.setImageResource(R.drawable.ic_flux_tab_close);close.setColorFilter(active?0xFF34D399:0xFF94A3B8);close.setScaleType(android.widget.ImageView.ScaleType.CENTER);
            close.setContentDescription(fluxTr("Закрыть: ","Close: ")+labels.get(i));
            close.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x2634D399),null,new android.graphics.drawable.ColorDrawable(0xFFFFFFFF)));
            close.setOnClickListener(v->fluxCloseSession(session));
            item.addView(close,new android.widget.LinearLayout.LayoutParams(Math.round(48*density),-1));
            android.widget.LinearLayout.LayoutParams lp=new android.widget.LinearLayout.LayoutParams(-2,-1);lp.setMargins(Math.round(3*density),0,Math.round(3*density),0);tabs.addView(item,lp);
            if(active)selected=item;
        }
        refreshFluxTabIndicators();
        if(selected==null){fluxLastVisibleSession=null;return;}
        if(fluxLastVisibleSession!=activeSession||!unchanged){
            final android.view.View target=selected;
            android.widget.HorizontalScrollView scroll=findViewById(R.id.flux_tabs_scroll);
            if(scroll!=null)scroll.post(()->{
                if(target.getParent()!=tabs||getCurrentSession()!=activeSession||target.getWidth()==0)return;
                int left=target.getLeft(),right=target.getRight(),offset=scroll.getScrollX(),width=scroll.getWidth();
                if(left<offset)scroll.smoothScrollTo(left,0);else if(right>offset+width)scroll.smoothScrollTo(Math.max(left,right-width),0);
                fluxLastVisibleSession=activeSession;
            });
        }
    }

    public void termuxSessionListNotifyUpdated() {
        if (mTermuxSessionListViewController != null) mTermuxSessionListViewController.notifyDataSetChanged();
        refreshFluxTabs();
    }

    public boolean isVisible() {
        return mIsVisible;
    }

    public boolean isOnResumeAfterOnCreate() {
        return mIsOnResumeAfterOnCreate;
    }

    public boolean isActivityRecreated() {
        return mIsActivityRecreated;
    }



    public TermuxService getTermuxService() {
        return mTermuxService;
    }

    public TerminalView getTerminalView() {
        return mTerminalView;
    }

    public TermuxTerminalViewClient getTermuxTerminalViewClient() {
        return mTermuxTerminalViewClient;
    }

    public TermuxTerminalSessionActivityClient getTermuxTerminalSessionClient() {
        return mTermuxTerminalSessionActivityClient;
    }

    @Nullable
    public TerminalSession getCurrentSession() {
        if (mTerminalView != null)
            return mTerminalView.getCurrentSession();
        else
            return null;
    }

    public TermuxAppSharedPreferences getPreferences() {
        return mPreferences;
    }

    public TermuxAppSharedProperties getProperties() {
        return mProperties;
    }




    public static void updateTermuxActivityStyling(Context context, boolean recreateActivity) {
        // Make sure that terminal styling is always applied.
        Intent stylingIntent = new Intent(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        stylingIntent.putExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, recreateActivity);
        context.sendBroadcast(stylingIntent);
    }

    private void registerTermuxActivityBroadcastReceiver() {
        IntentFilter intentFilter = new IntentFilter();
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_RELOAD_STYLE);
        intentFilter.addAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);

        registerReceiver(mTermuxActivityBroadcastReceiver, intentFilter);
    }

    private void unregisterTermuxActivityBroadcastReceiver() {
        unregisterReceiver(mTermuxActivityBroadcastReceiver);
    }

    private void fixTermuxActivityBroadcastReceiverIntent(Intent intent) {
        if (intent == null) return;

        String extraReloadStyle = intent.getStringExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
        if ("storage".equals(extraReloadStyle)) {
            intent.removeExtra(TERMUX_ACTIVITY.EXTRA_RELOAD_STYLE);
            intent.setAction(TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS);
        }
    }

    class TermuxActivityBroadcastReceiver extends BroadcastReceiver {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (intent == null) return;

            if (mIsVisible) {
                fixTermuxActivityBroadcastReceiverIntent(intent);

                switch (intent.getAction()) {
                    case TERMUX_ACTIVITY.ACTION_NOTIFY_APP_CRASH:
                        Logger.logDebug(LOG_TAG, "Received intent to notify app crash");
                        TermuxCrashUtils.notifyAppCrashFromCrashLogFile(context, LOG_TAG);
                        return;
                    case TERMUX_ACTIVITY.ACTION_RELOAD_STYLE:
                        Logger.logDebug(LOG_TAG, "Received intent to reload styling");
                        reloadActivityStyling(intent.getBooleanExtra(TERMUX_ACTIVITY.EXTRA_RECREATE_ACTIVITY, true));
                        return;
                    case TERMUX_ACTIVITY.ACTION_REQUEST_PERMISSIONS:
                        Logger.logDebug(LOG_TAG, "Received intent to request storage permissions");
                        requestStoragePermission(false);
                        return;
                    default:
                }
            }
        }
    }

    private void reloadActivityStyling(boolean recreateActivity) {
        if (mProperties != null) {
            reloadProperties();

            if (mExtraKeysView != null) {
                mExtraKeysView.setButtonTextAllCaps(mProperties.shouldExtraKeysTextBeAllCaps());
                mExtraKeysView.reload(mTermuxTerminalExtraKeys.getExtraKeysInfo(), mTerminalToolbarDefaultHeight);
            }

            // Update NightMode.APP_NIGHT_MODE
            TermuxThemeUtils.setAppNightMode(mProperties.getNightMode());
        }

        setMargins();
        setTerminalToolbarHeight();

        FileReceiverActivity.updateFileReceiverActivityComponentsState(this);

        if (mTermuxTerminalSessionActivityClient != null)
            mTermuxTerminalSessionActivityClient.onReloadActivityStyling();

        if (mTermuxTerminalViewClient != null)
            mTermuxTerminalViewClient.onReloadActivityStyling();

        // To change the activity and drawer theme, activity needs to be recreated.
        // It will destroy the activity, including all stored variables and views, and onCreate()
        // will be called again. Extra keys input text, terminal sessions and transcripts will be preserved.
        if (recreateActivity) {
            Logger.logDebug(LOG_TAG, "Recreating activity");
            TermuxActivity.this.recreate();
        }
    }



    public static void startTermuxActivity(@NonNull final Context context) {
        ActivityUtils.startActivity(context, newInstance(context));
    }

    public static Intent newInstance(@NonNull final Context context) {
        Intent intent = new Intent(context, TermuxActivity.class);
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        return intent;
    }


    private FluxUpdateUi fluxUpdateUi;

    @Override
    protected void onPause() {
        if (fluxUpdateUi != null) fluxUpdateUi.onPause();
        super.onPause();
    }

    public void showFluxUpdateSettings() {
        if (fluxUpdateUi == null) return;
        fluxUpdateUi.showSettings();
    }
}
