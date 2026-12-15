package io.github.venompool888.capsulesms;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.AlertDialog;
import android.app.role.RoleManager;
import android.content.Intent;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.ContentObserver;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Telephony;
import android.provider.ContactsContract;
import android.provider.OpenableColumns;
import android.telephony.SubscriptionInfo;
import android.telephony.SubscriptionManager;
import android.text.Editable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.TextWatcher;
import android.text.method.LinkMovementMethod;
import android.text.style.ClickableSpan;
import android.text.style.ReplacementSpan;
import android.text.format.DateUtils;
import android.text.format.DateFormat;
import android.util.Log;
import android.util.Patterns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;
import android.widget.Button;
import android.widget.BaseAdapter;
import android.widget.AbsListView;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import io.github.venompool888.capsulesms.sms.CloudMessageOriginStore;
import io.github.venompool888.capsulesms.sms.CopyOtpReceiver;
import io.github.venompool888.capsulesms.sms.MmsSender;
import io.github.venompool888.capsulesms.sms.SmsDeliverReceiver;
import io.github.venompool888.capsulesms.sms.SmsModels;
import io.github.venompool888.capsulesms.sms.SmsRepository;
import io.github.venompool888.capsulesms.sms.SmsSender;
import io.github.venompool888.capsulesms.sms.SmsUriParser;
import io.github.venompool888.capsulesms.sms.TrashCleanupScheduler;
import io.github.venompool888.capsulesms.sms.TrashStore;
import io.github.venompool888.capsulesms.sms.VerificationAnnotationStore;
import io.github.venompool888.capsulesms.sync.AdvancedSettingsActivity;
import io.github.venompool888.capsulesms.sync.CloudSyncActivity;
import io.github.venompool888.capsulesms.sync.CloudSyncConfig;
import io.github.venompool888.capsulesms.sync.CloudSyncEngine;
import io.github.venompool888.capsulesms.sync.CloudSyncScheduler;
import io.github.venompool888.capsulesms.ui.motion.Motion;
import io.github.venompool888.capsulesms.ui.motion.RollingNumberView;
import io.github.venompool888.capsulesms.ui.motion.SwipeToDeleteTouchHelper;

import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;

import java.util.List;
import java.util.ArrayList;
import java.util.Locale;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.io.InputStream;
import org.json.JSONArray;
import org.json.JSONObject;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.ConcurrentHashMap;

public final class MainActivity extends Activity {
    private static final int REQUEST_ROLE = 100;
    private static final int REQUEST_PERMISSIONS = 101;
    private static final int REQUEST_CONTACT = 102;
    private static final int REQUEST_ATTACHMENTS = 103;
    private static final int EDGE_SCROLLBAR_GUTTER_DP = 16;
    private static final int CONVERSATION_SCROLLBAR_GUTTER_DP = 4;
    private static final int MESSAGE_EDGE_MARGIN_DP = 8;
    private static final float MESSAGE_MAX_WIDTH_FRACTION = 0.82f;
    private static final String ACTION_MANUAL_VERIFICATION =
            "io.github.venompool888.capsulesms.MANUAL_VERIFICATION";
    private static final int MESSAGE_PAGE_SIZE = 40;
    private static final long OBSERVER_REFRESH_WINDOW_MS = 250L;
    private static final int OLDER_MESSAGES_TRIGGER_DP = 240;
    private static final String SNAPSHOT_PREFS = "inbox_snapshot";
    private static final String SNAPSHOT_KEY = "conversations";
    private static final String STATE_SHOWING_TRASH = "state_showing_trash";
    private static final String STATE_CURRENT_ADDRESS = "state_current_address";
    private static final String STATE_CURRENT_THREAD_ID = "state_current_thread_id";
    private static final String STATE_CURRENT_RECIPIENTS = "state_current_recipients";
    private static final String STATE_COMPOSER_DRAFT = "state_composer_draft";
    private static final String STATE_COMPOSER_ADDRESS = "state_composer_address";
    private static final String STATE_SELECTED_SUB_ID = "state_selected_sub_id";
    private static final String STATE_USE_REMOTE_REPLY = "state_use_remote_reply";
    private static final String STATE_REMOTE_REPLY_OVERRIDDEN = "state_remote_reply_overridden";
    private static final int MAX_CONTACTS_TO_RESOLVE = 500;
    private static final int MENU_CLOUD_SYNC = 1;
    private static final int MENU_TRASH = 2;
    private static final int MENU_LAUNCHER_ICON = 3;
    private static final int MENU_TYPOGRAPHY = 4;
    private static final int MENU_LANGUAGE = 5;
    private static final int MENU_ADVANCED = 6;
    private static final int MENU_DEFAULT_SMS = 7;
    private static final int MENU_LINK_OPEN = 101;
    private static final int MENU_LINK_COPY = 102;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private UiPalette palette;
    private LayoutProfile layoutProfile;
    private TypographyPreferences typography;
    private String appliedTypographySignature;
    private LinearLayout root;
    private FluidRibbonDrawables.HeaderWaveDrawable rootHeaderWash;
    private int statusBarTopInsetPx;
    private int currentWaveBodyHeightDp = 112;
    private String currentAddress;
    private long currentThreadId = -1L;
    private List<String> currentRecipients = List.of();
    private List<SmsModels.Conversation> inboxConversations;
    private final Map<String, ContactIdentity> contactIdentities = new HashMap<>();
    private final Map<Integer, Integer> subscriptionSlots = new HashMap<>();
    private final List<SimChoice> simChoices = new ArrayList<>();
    private int selectedSubscriptionId = SubscriptionManager.INVALID_SUBSCRIPTION_ID;
    private CloudMessageOriginStore.Origin currentRemoteOrigin;
    private boolean useRemoteReply;
    private boolean remoteReplyOverridden;
    private LinearLayout activeRouteBar;
    private boolean activeRouteBarAllowsRemote;
    private String pendingComposerDraft;
    private String pendingComposerAddress;
    private LinearLayout inboxSyncBadge;
    private View inboxSyncDot;
    private TextView inboxSyncLabel;
    private EditText activeComposerBody;
    private EditText composerAddressInput;
    private final List<SmsModels.Attachment> pendingAttachments = new ArrayList<>();
    private TextView attachmentSummary;
    private ImageButton attachmentButton;
    private ImageButton activeSendButton;
    private FrameLayout inboxFrame;
    private ListView inboxList;
    private String inboxScrollAnchorAddress;
    private int inboxScrollAnchorOffset;
    private View inboxLoading;
    private int inboxGeneration;
    private boolean screenInitialized;
    private boolean defaultSmsStateKnown;
    private boolean lastDefaultSmsState;
    private boolean showingTrash;
    private boolean smsObserverRegistered;
    private int providerRefreshGeneration;
    private final List<View> cachedInboxViews = new ArrayList<>();
    private final Map<String, List<SmsModels.Message>> messageCache = new ConcurrentHashMap<>();
    private final Set<Long> selectedMessageIds = new LinkedHashSet<>();
    private final Map<Long, View> messageRows = new HashMap<>();
    private final Map<Long, Integer> lastSeenUnreadCounts = new HashMap<>();
    private final Set<Long> seenOtpMessageIds = new HashSet<>();
    private final Map<String, Set<Long>> seenThreadMessageIds = new HashMap<>();
    private String pendingSentConversationKey;
    private TextView conversationTitle;
    private RollingNumberView conversationSelectionTitle;
    private TextView conversationSelect;
    private ImageButton conversationDelete;
    private LinearLayout conversationMessages;
    private ScrollView conversationScroll;
    private boolean messageSelectionMode;
    private List<SmsModels.Message> loadedMessages = List.of();
    private boolean hasOlderMessages;
    private boolean loadingOlderMessages;
    private boolean refreshAfterOlderMessages;
    private View olderMessagesIndicator;
    private VerificationAnnotationStore verificationAnnotations;
    private int hiddenSettingsTapCount;
    private long hiddenSettingsLastTapAt;
    private final OnBackInvokedCallback backCallback = this::handleBack;
    private final Handler observerHandler = new Handler(Looper.getMainLooper());
    private boolean observerRefreshScheduled;
    private final Runnable observerRefresh = () -> {
        observerRefreshScheduled = false;
        refreshInboxFromProvider();
    };
    // A sync burst inserts messages one by one and each insert notifies both the SMS and MMS
    // URIs. Coalesce those into at most one full inbox rescan per window instead of one each.
    private final ContentObserver smsObserver = new ContentObserver(observerHandler) {
        @Override public void onChange(boolean selfChange, Uri uri) {
            if (observerRefreshScheduled) return;
            observerRefreshScheduled = true;
            observerHandler.postDelayed(observerRefresh, OBSERVER_REFRESH_WINDOW_MS);
        }
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        palette = UiPalette.from(this);
        layoutProfile = LayoutProfile.from(this);
        typography = new TypographyPreferences(this);
        appliedTypographySignature = typography.signature();
        palette.applySystemBars(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipToPadding(false);
        rootHeaderWash = FluidRibbonDrawables.rootHeaderWash(palette, dp(128));
        root.setBackground(rootHeaderWash);
        applySystemBarInsets();
        setContentView(root);
        getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                OnBackInvokedDispatcher.PRIORITY_DEFAULT, backCallback);
        verificationAnnotations = new VerificationAnnotationStore(this);
        if (state != null) {
            restoreSavedState(state);
        } else {
            handleLaunchIntent(getIntent());
        }
        io.execute(() -> new TrashStore(this).purgeExpired());
        TrashCleanupScheduler.schedule(this);
        CloudSyncScheduler.schedulePeriodic(this);
        ensureSmsRole();
    }

    @Override protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        outState.putBoolean(STATE_SHOWING_TRASH, showingTrash);
        if (currentAddress != null) {
            outState.putString(STATE_CURRENT_ADDRESS, currentAddress);
        }
        outState.putLong(STATE_CURRENT_THREAD_ID, currentThreadId);
        if (currentRecipients != null && !currentRecipients.isEmpty()) {
            outState.putStringArrayList(STATE_CURRENT_RECIPIENTS, new ArrayList<>(currentRecipients));
        }
        String draft = activeComposerBody != null
                ? activeComposerBody.getText().toString() : pendingComposerDraft;
        if (draft != null && !draft.isEmpty()) {
            outState.putString(STATE_COMPOSER_DRAFT, draft);
        }
        String addrDraft = composerAddressInput != null
                ? composerAddressInput.getText().toString() : pendingComposerAddress;
        if (addrDraft != null && !addrDraft.isEmpty()) {
            outState.putString(STATE_COMPOSER_ADDRESS, addrDraft);
        }
        outState.putInt(STATE_SELECTED_SUB_ID, selectedSubscriptionId);
        outState.putBoolean(STATE_USE_REMOTE_REPLY, useRemoteReply);
        outState.putBoolean(STATE_REMOTE_REPLY_OVERRIDDEN, remoteReplyOverridden);
    }

    private void restoreSavedState(Bundle state) {
        showingTrash = state.getBoolean(STATE_SHOWING_TRASH, false);
        currentAddress = state.containsKey(STATE_CURRENT_ADDRESS)
                ? state.getString(STATE_CURRENT_ADDRESS) : null;
        currentThreadId = state.getLong(STATE_CURRENT_THREAD_ID, -1L);
        ArrayList<String> savedRecipients = state.getStringArrayList(STATE_CURRENT_RECIPIENTS);
        currentRecipients = savedRecipients == null ? List.of() : List.copyOf(savedRecipients);
        pendingComposerDraft = state.getString(STATE_COMPOSER_DRAFT, null);
        pendingComposerAddress = state.getString(STATE_COMPOSER_ADDRESS, null);
        selectedSubscriptionId = state.getInt(
                STATE_SELECTED_SUB_ID, SubscriptionManager.INVALID_SUBSCRIPTION_ID);
        useRemoteReply = state.getBoolean(STATE_USE_REMOTE_REPLY, false);
        remoteReplyOverridden = state.getBoolean(STATE_REMOTE_REPLY_OVERRIDDEN, false);
    }

    private void applySystemBarInsets() {
        int horizontalPadding = dp(layoutProfile.contentHorizontalPaddingDp);
        int verticalPadding = dp(8);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            android.graphics.Insets systemBars = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            android.graphics.Insets ime = insets.getInsets(WindowInsets.Type.ime());
            boolean keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
            int bottomInset = keyboardVisible
                    ? Math.max(systemBars.bottom, ime.bottom) : systemBars.bottom;
            statusBarTopInsetPx = systemBars.top;
            if (rootHeaderWash != null) {
                rootHeaderWash.setWaveBottomPx(statusBarTopInsetPx + dp(currentWaveBodyHeightDp));
            }
            view.setPadding(
                    horizontalPadding + systemBars.left,
                    verticalPadding + systemBars.top,
                    horizontalPadding + systemBars.right,
                    verticalPadding + bottomInset);
            if (keyboardVisible) {
                if (activeComposerBody != null && activeComposerBody.hasFocus()) {
                    view.post(this::scrollConversationToBottom);
                } else {
                    view.postDelayed(() -> {
                    WindowInsets current = view.getRootWindowInsets();
                    if (current == null || !current.isVisible(WindowInsets.Type.ime())) return;
                    if (activeComposerBody == null || !activeComposerBody.isAttachedToWindow()
                            || !activeComposerBody.hasFocus()) {
                        android.view.WindowInsetsController controller =
                                view.getWindowInsetsController();
                        if (controller != null) controller.hide(WindowInsets.Type.ime());
                        return;
                    }
                    scrollConversationToBottom();
                    }, 220L);
                }
            }
            return insets;
        });
        root.setPadding(horizontalPadding, verticalPadding, horizontalPadding, verticalPadding);
        root.requestApplyInsets();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleLaunchIntent(intent);
        if (screenInitialized && currentAddress != null
                && !ACTION_MANUAL_VERIFICATION.equals(intent.getAction())) {
            if (currentAddress.isEmpty()) showComposer();
            else showConversation(currentAddress);
            return;
        }
        if (ACTION_MANUAL_VERIFICATION.equals(intent.getAction())) {
            inboxConversations = null;
            cachedInboxViews.clear();
            if (screenInitialized) showInbox();
        }
    }

    @Override protected void onResume() {
        super.onResume();
        String typographySignature = typography.signature();
        boolean typographyChanged = !typographySignature.equals(appliedTypographySignature);
        appliedTypographySignature = typographySignature;
        boolean isDefaultSms = isDefaultSmsApp();
        boolean defaultSmsStateChanged = defaultSmsStateKnown
                && lastDefaultSmsState != isDefaultSms;
        defaultSmsStateKnown = true;
        lastDefaultSmsState = isDefaultSms;
        if (defaultSmsStateChanged) cachedInboxViews.clear();
        if (!screenInitialized) {
            screenInitialized = true;
            if (showingTrash) showTrash();
            else if (currentAddress == null) showInbox();
            else if (currentAddress.isEmpty()) showComposer();
            else showConversation(currentAddress);
        } else if (typographyChanged && !showingTrash) {
            cachedInboxViews.clear();
            if (currentAddress == null) showInbox();
            else if (currentAddress.isEmpty()) showComposer();
            else showConversation(currentAddress);
        } else if (defaultSmsStateChanged && currentAddress == null && !showingTrash) {
            showInbox();
        } else {
            refreshInboxSyncBadgeAsync();
            refreshInboxFromProvider();
        }
        CloudSyncScheduler.scheduleImmediate(this);
        CloudSyncScheduler.startRealtime(this);
    }

    @Override protected void onStart() {
        super.onStart();
        if (!smsObserverRegistered) {
            getContentResolver().registerContentObserver(Telephony.Sms.CONTENT_URI, true, smsObserver);
            getContentResolver().registerContentObserver(Telephony.Mms.CONTENT_URI, true, smsObserver);
            smsObserverRegistered = true;
        }
    }

    @Override protected void onStop() {
        if (smsObserverRegistered) {
            getContentResolver().unregisterContentObserver(smsObserver);
            smsObserverRegistered = false;
            observerHandler.removeCallbacks(observerRefresh);
            observerRefreshScheduled = false;
        }
        super.onStop();
    }

    private void handleBack() {
        if (messageSelectionMode) {
            clearMessageSelection();
        } else if (showingTrash) {
            showInbox();
        } else if (currentAddress != null) {
            currentAddress = null;
            showInbox();
        } else {
            finish();
        }
    }

    private void handleLaunchIntent(Intent intent) {
        boolean debuggable = (getApplicationInfo().flags
                & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
        if (debuggable && ACTION_MANUAL_VERIFICATION.equals(intent.getAction())) {
            verificationAnnotations.put(
                    intent.getLongExtra("message_id", -1), intent.getStringExtra("code"));
            return;
        }
        SmsUriParser.Parsed parsed = SmsUriParser.fromIntent(intent);
        if (parsed.address != null) {
            currentThreadId = -1L;
            currentRecipients = List.of();
            currentAddress = parsed.address;
            remoteReplyOverridden = false;
            showingTrash = false;
        } else if (parsed.body != null && Intent.ACTION_SENDTO.equals(intent.getAction())) {
            currentThreadId = -1L;
            currentRecipients = List.of();
            currentAddress = "";
            showingTrash = false;
        }
        if (parsed.body != null) {
            pendingComposerDraft = parsed.body;
        }
    }

    private void ensureSmsRole() {
        RoleManager roles = getSystemService(RoleManager.class);
        if (roles.isRoleAvailable(RoleManager.ROLE_SMS) && !roles.isRoleHeld(RoleManager.ROLE_SMS)) {
            startActivityForResult(roles.createRequestRoleIntent(RoleManager.ROLE_SMS), REQUEST_ROLE);
        } else {
            requestRuntimePermissions();
        }
    }

    private void requestRuntimePermissions() {
        String[] candidates = {
                Manifest.permission.READ_SMS,
                Manifest.permission.SEND_SMS,
                Manifest.permission.RECEIVE_SMS,
                Manifest.permission.RECEIVE_MMS,
                Manifest.permission.RECEIVE_WAP_PUSH,
                Manifest.permission.READ_PHONE_STATE,
                Manifest.permission.READ_PHONE_NUMBERS,
                Manifest.permission.POST_NOTIFICATIONS,
                Manifest.permission.READ_CONTACTS
        };
        List<String> missing = new ArrayList<>();
        for (String permission : candidates) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) {
                missing.add(permission);
            }
        }
        if (!missing.isEmpty()) {
            requestPermissions(missing.toArray(new String[0]), REQUEST_PERMISSIONS);
        }
    }

    @Override public void onRequestPermissionsResult(
            int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_PERMISSIONS && currentAddress == null) showInbox();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_ROLE) {
            if (resultCode == RESULT_OK) requestRuntimePermissions();
            else Toast.makeText(this, R.string.default_sms_role_toast, Toast.LENGTH_LONG).show();
        } else if (requestCode == REQUEST_CONTACT && resultCode == RESULT_OK && data != null) {
            fillRecipientFromContact(data.getData());
        } else if (requestCode == REQUEST_ATTACHMENTS && resultCode == RESULT_OK && data != null) {
            receiveSelectedAttachments(data);
        }
    }

    private void showInbox() {
        showingTrash = false;
        messageSelectionMode = false;
        selectedMessageIds.clear();
        currentAddress = null;
        currentThreadId = -1L;
        currentRecipients = List.of();
        currentRemoteOrigin = null;
        useRemoteReply = false;
        remoteReplyOverridden = false;
        activeRouteBar = null;
        activeComposerBody = null;
        composerAddressInput = null;
        pendingComposerDraft = null;
        pendingComposerAddress = null;
        activeSendButton = null;
        pendingAttachments.clear();
        attachmentSummary = null;
        attachmentButton = null;
        if (!cachedInboxViews.isEmpty()) {
            updateRootWaveHeight(112);
            root.removeAllViews();
            for (View view : cachedInboxViews) root.addView(view);
            cachedInboxViews.clear();
            refreshInboxSyncBadgeAsync();
            animateScreenIn(-1);
            return;
        }
        updateRootWaveHeight(112);
        inboxFrame = null;
        int generation = ++inboxGeneration;
        if (inboxConversations == null) inboxConversations = loadInboxSnapshot();
        refreshSubscriptionSlots();
        root.removeAllViews();

        LinearLayout brandRow = row();
        brandRow.setPadding(dp(4), dp(2), dp(2), dp(8));
        ImageView brandIcon = new ImageView(this);
        brandIcon.setImageResource(R.mipmap.ic_launcher_material_fluid);
        brandIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        brandIcon.setContentDescription(null);
        LinearLayout.LayoutParams brandIconParams = new LinearLayout.LayoutParams(dp(24), dp(24));
        brandIconParams.setMargins(0, 0, dp(8), 0);
        brandRow.addView(brandIcon, brandIconParams);
        TextView brandTitle = text(getString(R.string.app_name), 17, palette.textPrimary);
        brandTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        brandRow.addView(brandTitle, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout syncBadge = row();
        inboxSyncBadge = syncBadge;
        syncBadge.setPadding(dp(9), dp(4), dp(9), dp(4));
        syncBadge.setClickable(true);
        syncBadge.setFocusable(true);
        Motion.attachPressScale(syncBadge);
        syncBadge.setOnClickListener(v -> {
            Motion.performTick(v);
            startActivity(new Intent(this, CloudSyncActivity.class));
        });
        View liveDot = new View(this);
        inboxSyncDot = liveDot;
        LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(7), dp(7));
        dotParams.setMargins(0, 0, dp(5), 0);
        syncBadge.addView(liveDot, dotParams);
        TextView syncLabel = text(getString(R.string.sync_badge_live), 11, palette.verificationText);
        inboxSyncLabel = syncLabel;
        syncLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        syncBadge.addView(syncLabel);
        syncBadge.setVisibility(View.GONE);
        brandRow.addView(syncBadge);
        refreshInboxSyncBadgeAsync();
        root.addView(brandRow);

        LinearLayout header = row();
        header.setPadding(0, dp(2), 0, dp(10));

        ImageButton menu = new ImageButton(this);
        menu.setImageResource(android.R.drawable.ic_menu_sort_by_size);
        menu.setColorFilter(palette.textPrimary);
        menu.setBackground(FluidRibbonDrawables.rippleWrap(
                new ColorDrawable(Color.TRANSPARENT), dp(14), palette.ripple));
        Motion.attachPressScale(menu);
        menu.setContentDescription(getString(R.string.menu_button_cd));
        menu.setOnClickListener(v -> {
            Motion.performTick(v);
            showInboxMenu(v);
        });
        header.addView(menu, new LinearLayout.LayoutParams(dp(40), dp(46)));

        EditText search = new EditText(this);
        search.setHint(R.string.search_sms_hint);
        setInboxTextSize(search, 17);
        search.setTextColor(palette.textPrimary);
        search.setHintTextColor(palette.textMuted);
        search.setSingleLine(true);
        search.setCompoundDrawablesWithIntrinsicBounds(android.R.drawable.ic_menu_search, 0, 0, 0);
        search.setCompoundDrawablePadding(dp(10));
        search.setPadding(dp(18), 0, dp(18), 0);
        final GradientDrawable searchBg = FluidRibbonDrawables.borderedCard(
                palette.searchFill, palette.border, dp(28), dp(1));
        search.setBackground(searchBg);
        search.setOnFocusChangeListener((v, hasFocus) -> animateFocusStroke(search, searchBg, hasFocus));
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence value, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence value, int start, int before, int count) {
                if (inboxConversations != null) {
                    renderConversationFrame(filterConversations(value.toString()), false);
                }
            }
            @Override public void afterTextChanged(Editable value) {}
        });
        LinearLayout.LayoutParams searchParams = new LinearLayout.LayoutParams(
                0, dp(layoutProfile.searchHeightDp), 1);
        header.addView(search, searchParams);
        root.addView(header);

        if (!isDefaultSmsApp()) {
            TextView banner = text(getString(R.string.default_sms_banner), 14, Color.WHITE);
            banner.setPadding(dp(14), dp(12), dp(14), dp(12));
            banner.setBackground(FluidRibbonDrawables.rippleWrap(
                    rounded(palette.violet, 14), dp(14), palette.rippleOnAccent));
            Motion.attachPressScale(banner);
            banner.setOnClickListener(v -> {
                Motion.performTick(v);
                ensureSmsRole();
            });
            root.addView(banner, matchWrap(dp(8)));
        }

        inboxLoading = null;
        renderConversationFrame(inboxConversations);
        animateScreenIn(-1);

        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) {
            if (inboxLoading instanceof TextView) {
                ((TextView) inboxLoading).setText(R.string.permission_read_sms_required);
            }
            return;
        }
        Set<String> knownContactsSnapshot = new HashSet<>(contactIdentities.keySet());
        io.execute(() -> {
            List<SmsModels.Conversation> conversations = new SmsRepository(this).conversations();
            saveInboxSnapshot(conversations);
            int initialBatch = Math.min(12, conversations.size());
            Map<String, ContactIdentity> firstBatch = loadContactIdentities(
                    conversations.subList(0, initialBatch), knownContactsSnapshot);
            runOnUiThread(() -> {
                if (generation != inboxGeneration || currentAddress != null) return;
                boolean conversationsChanged = !sameConversations(inboxConversations, conversations);
                boolean contactsChanged = mergeContactIdentities(firstBatch);
                inboxConversations = conversations;
                if (conversationsChanged || contactsChanged) renderConversationFrame(conversations);
                prefetchRecentMessages(conversations);
            });
            if (conversations.size() > initialBatch) {
                Set<String> alreadyKnown = new HashSet<>(knownContactsSnapshot);
                alreadyKnown.addAll(firstBatch.keySet());
                int limit = Math.min(MAX_CONTACTS_TO_RESOLVE, conversations.size());
                Map<String, ContactIdentity> remainingContacts = loadContactIdentities(
                        conversations.subList(initialBatch, limit), alreadyKnown);
                if (!remainingContacts.isEmpty()) {
                    runOnUiThread(() -> {
                        if (generation != inboxGeneration || currentAddress != null) return;
                        if (mergeContactIdentities(remainingContacts) && inboxList != null
                                && inboxList.getAdapter() instanceof BaseAdapter) {
                            ((BaseAdapter) inboxList.getAdapter()).notifyDataSetChanged();
                        }
                    });
                }
            }
        });
    }

    private void refreshInboxSyncBadgeAsync() {
        LinearLayout badge = inboxSyncBadge;
        View dot = inboxSyncDot;
        TextView label = inboxSyncLabel;
        if (badge == null || dot == null || label == null) return;
        io.execute(() -> {
            CloudSyncConfig cfg = new CloudSyncConfig(this);
            boolean hasConnection = cfg.hasStoredConnection();
            boolean connected = hasConnection && cfg.isConnected();
            boolean revoked = cfg.isAuthRevoked();
            String lastError = cfg.lastError();
            boolean healthy = connected && !revoked && (lastError == null || lastError.isBlank());
            runOnUiThread(() -> {
                if (badge != inboxSyncBadge || isFinishing() || isDestroyed()) return;
                if (!hasConnection) {
                    badge.setVisibility(View.GONE);
                    return;
                }
                badge.setVisibility(View.VISIBLE);
                if (healthy) {
                    badge.setBackground(FluidRibbonDrawables.rippleWrap(
                            FluidRibbonDrawables.borderedCard(
                                    palette.verificationSurface, palette.border, dp(999), dp(1)),
                            dp(999), palette.ripple));
                    dot.setBackground(rounded(palette.ribbonEnd, 4));
                    label.setText(R.string.sync_badge_live);
                    label.setTextColor(palette.verificationText);
                    badge.setContentDescription(getString(R.string.sync_badge_live_cd));
                } else {
                    badge.setBackground(FluidRibbonDrawables.rippleWrap(
                            FluidRibbonDrawables.borderedCard(
                                    palette.dangerSurface, palette.danger, dp(999), dp(1)),
                            dp(999), palette.ripple));
                    dot.setBackground(rounded(palette.danger, 4));
                    label.setText(revoked ? R.string.sync_badge_revoked : R.string.sync_badge_error);
                    label.setTextColor(palette.danger);
                    badge.setContentDescription(getString(R.string.sync_badge_error_cd));
                }
            });
        });
    }

    private boolean mergeContactIdentities(Map<String, ContactIdentity> additions) {
        if (additions == null || additions.isEmpty()) return false;
        boolean changed = false;
        for (Map.Entry<String, ContactIdentity> entry : additions.entrySet()) {
            ContactIdentity prev = contactIdentities.put(entry.getKey(), entry.getValue());
            String prevName = prev == null ? null : prev.name;
            String nextName = entry.getValue() == null ? null : entry.getValue().name;
            if (!java.util.Objects.equals(prevName, nextName)
                    || ((prev == null || prev.photo == null)
                    != (entry.getValue() == null || entry.getValue().photo == null))) {
                changed = true;
            }
        }
        return changed;
    }

    private List<SmsModels.Conversation> loadInboxSnapshot() {
        String raw = getSharedPreferences(SNAPSHOT_PREFS, MODE_PRIVATE).getString(SNAPSHOT_KEY, null);
        if (raw == null || raw.isBlank()) return new ArrayList<>();
        List<SmsModels.Conversation> result = new ArrayList<>();
        try {
            JSONArray values = new JSONArray(raw);
            for (int i = 0; i < values.length(); i++) {
                JSONObject value = values.getJSONObject(i);
                CloudMessageOriginStore.Origin origin = value.has("sourceDeviceId")
                        ? new CloudMessageOriginStore.Origin(
                                value.optString("sourceDeviceId", null),
                                value.optString("sourceDeviceName", null),
                                value.optInt("sourceSubscriptionId", -1),
                                value.optString("sourceLineNumber", null),
                                value.optInt("sourceSimSlot", -1))
                        : (value.isNull("sourceDeviceName") ? null
                                : CloudMessageOriginStore.Origin.deviceOnly(
                                        value.optString("sourceDeviceName", null)));
                String address = value.getString("address");
                result.add(new SmsModels.Conversation(
                        value.optLong("threadId", -1L), address,
                        jsonStrings(value.optJSONArray("recipients"), address),
                        value.optString("preview", ""), value.getLong("date"),
                        value.optInt("unread", 0),
                        value.optInt("subscriptionId", SubscriptionManager.INVALID_SUBSCRIPTION_ID),
                        value.optLong("latestMessageId", -1),
                        value.optInt("latestMessageType", Telephony.Sms.MESSAGE_TYPE_INBOX),
                        value.optBoolean("latestIsMms", false), origin));
            }
        } catch (Exception ignored) {
            return new ArrayList<>();
        }
        return result;
    }

    private void saveInboxSnapshot(List<SmsModels.Conversation> conversations) {
        JSONArray values = new JSONArray();
        int count = Math.min(500, conversations.size());
        for (int i = 0; i < count; i++) {
            SmsModels.Conversation conversation = conversations.get(i);
            try {
                JSONObject value = new JSONObject()
                        .put("threadId", conversation.threadId())
                        .put("address", conversation.address())
                        .put("recipients", new JSONArray(conversation.recipients()))
                        .put("preview", conversation.preview())
                        .put("date", conversation.date())
                        .put("unread", conversation.unread())
                        .put("subscriptionId", conversation.subscriptionId())
                        .put("latestMessageId", conversation.latestMessageId())
                        .put("latestMessageType", conversation.latestMessageType())
                        .put("latestIsMms", conversation.latestIsMms())
                        .put("sourceDeviceName", conversation.sourceDeviceName());
                if (conversation.origin() != null) {
                    value.put("sourceDeviceId", conversation.origin().deviceId)
                            .put("sourceSubscriptionId", conversation.origin().subscriptionId)
                            .put("sourceLineNumber", conversation.origin().lineNumber)
                            .put("sourceSimSlot", conversation.origin().simSlot);
                }
                values.put(value);
            } catch (Exception ignored) {}
        }
        getSharedPreferences(SNAPSHOT_PREFS, MODE_PRIVATE)
                .edit().putString(SNAPSHOT_KEY, values.toString()).apply();
    }

    private boolean sameConversations(
            List<SmsModels.Conversation> first, List<SmsModels.Conversation> second) {
        if (first == null || first.size() != second.size()) return false;
        for (int i = 0; i < first.size(); i++) {
            SmsModels.Conversation left = first.get(i);
            SmsModels.Conversation right = second.get(i);
            if (!left.address().equals(right.address())
                    || left.threadId() != right.threadId()
                    || !left.recipients().equals(right.recipients())
                    || !left.preview().equals(right.preview())
                    || left.date() != right.date() || left.unread() != right.unread()
                    || left.subscriptionId() != right.subscriptionId()
                    || left.latestMessageId() != right.latestMessageId()
                    || left.latestMessageType() != right.latestMessageType()
                    || left.latestIsMms() != right.latestIsMms()
                    || !sameOrigin(left.origin(), right.origin())) return false;
        }
        return true;
    }

    private List<String> jsonStrings(JSONArray values, String fallback) {
        if (values == null) return List.of(fallback);
        List<String> result = new ArrayList<>();
        for (int i = 0; i < values.length(); i++) {
            String value = values.optString(i, "");
            if (!value.isBlank()) result.add(value);
        }
        return result.isEmpty() ? List.of(fallback) : result;
    }

    private List<SmsModels.Conversation> filterConversations(String query) {
        String needle = query.trim().toLowerCase(Locale.getDefault());
        if (needle.isEmpty()) return inboxConversations;
        List<SmsModels.Conversation> filtered = new ArrayList<>();
        for (SmsModels.Conversation conversation : inboxConversations) {
            if (conversationDisplayTitle(conversation.recipients(), conversation.address())
                            .toLowerCase(Locale.getDefault()).contains(needle)
                    || conversation.address().toLowerCase(Locale.getDefault()).contains(needle)
                    || conversation.preview().toLowerCase(Locale.getDefault()).contains(needle)) {
                filtered.add(conversation);
            }
        }
        return filtered;
    }

    private void renderConversationFrame(List<SmsModels.Conversation> conversations) {
        renderConversationFrame(conversations, true);
    }

    private void renderConversationFrame(
            List<SmsModels.Conversation> conversations, boolean animateRows) {
        captureInboxScrollPosition();
        if (inboxFrame != null) root.removeView(inboxFrame);
        FrameLayout frame = new FrameLayout(this);
        inboxFrame = frame;
        ListView list = new ListView(this);
        inboxList = list;
        list.setClipToPadding(false);
        list.setPadding(0, dp(2), dp(EDGE_SCROLLBAR_GUTTER_DP), dp(88));
        list.setDivider(new ColorDrawable(Color.TRANSPARENT));
        list.setDividerHeight(dp(7));
        list.setSelector(android.R.color.transparent);
        list.setVerticalScrollBarEnabled(false);
        list.setAdapter(new BaseAdapter() {
            @Override public boolean hasStableIds() { return true; }
            @Override public int getCount() { return conversations.size(); }
            @Override public SmsModels.Conversation getItem(int position) {
                return conversations.get(position);
            }
            @Override public long getItemId(int position) {
                return conversationStableId(conversations.get(position));
            }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                return bindConversationRow(convertView, getItem(position));
            }
        });
        TextView empty = text(getString(inboxConversations != null && inboxConversations.isEmpty()
                ? R.string.inbox_empty
                : R.string.inbox_search_empty), 17, palette.textMuted);
        empty.setGravity(Gravity.CENTER);
        frame.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setEmptyView(empty);
        frame.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View scrollbarThumb = new View(this);
        scrollbarThumb.setBackground(rounded(palette.scrollThumb, 2));
        scrollbarThumb.setElevation(dp(12));
        scrollbarThumb.setAlpha(0f);
        scrollbarThumb.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams scrollbarParams = new FrameLayout.LayoutParams(
                dp(2), dp(44), Gravity.END | Gravity.TOP);
        scrollbarParams.setMargins(0, 0, dp(2), 0);
        frame.addView(scrollbarThumb, scrollbarParams);
        Runnable fadeInboxScrollbar = () -> Motion.springAlpha(
                scrollbarThumb, 0f, Motion.Tier.SMOOTH,
                () -> scrollbarThumb.setVisibility(View.INVISIBLE));
        list.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override public void onScrollStateChanged(AbsListView view, int state) {
                scrollbarThumb.removeCallbacks(fadeInboxScrollbar);
                Motion.cancel(scrollbarThumb, "alpha");
                if (state == SCROLL_STATE_IDLE) {
                    if (Motion.isReducedMotion(MainActivity.this)) {
                        scrollbarThumb.setAlpha(0f);
                        scrollbarThumb.setVisibility(View.INVISIBLE);
                    } else {
                        scrollbarThumb.postDelayed(fadeInboxScrollbar, 650L);
                    }
                } else {
                    scrollbarThumb.setVisibility(View.VISIBLE);
                    scrollbarThumb.setAlpha(1f);
                }
            }

            @Override public void onScroll(
                    AbsListView view, int firstVisible, int visibleCount, int totalCount) {
                updateInboxScrollbar(scrollbarThumb, view, firstVisible, visibleCount, totalCount);
            }
        });
        restoreInboxScrollPosition(list, conversations);

        ImageButton compose = new ImageButton(this);
        compose.setImageResource(android.R.drawable.ic_input_add);
        compose.setColorFilter(Color.WHITE);
        compose.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.gradientPill(palette.accent, palette.accentEnd, dp(18)),
                dp(18), palette.rippleOnAccent));
        Motion.attachPressScale(compose);
        compose.setElevation(dp(10));
        compose.setContentDescription(getString(R.string.fab_new_message_cd));
        compose.setOnClickListener(v -> {
            Motion.performTick(v);
            showComposer();
        });
        FrameLayout.LayoutParams composeParams = new FrameLayout.LayoutParams(dp(58), dp(58),
                Gravity.END | Gravity.BOTTOM);
        composeParams.setMargins(0, 0, dp(8 + EDGE_SCROLLBAR_GUTTER_DP), dp(16));
        frame.addView(compose, composeParams);
        // Extend only the inbox frame through the root's right content inset to the screen edge.
        LinearLayout.LayoutParams frameParams = new LinearLayout.LayoutParams(
                getResources().getDisplayMetrics().widthPixels - root.getPaddingLeft(), 0, 1);
        root.addView(frame, frameParams);
    }

    private void updateInboxScrollbar(View thumb, AbsListView list, int firstVisible,
            int visibleCount, int totalCount) {
        int trackHeight = list.getHeight();
        if (trackHeight <= 0 || visibleCount <= 0 || totalCount <= visibleCount) {
            // Keep the gutter measured during the first layout; GONE would leave a 0px thumb.
            thumb.setVisibility(View.INVISIBLE);
            return;
        }
        thumb.setVisibility(View.VISIBLE);
        thumb.bringToFront();
        int thumbHeight = Math.max(dp(44), Math.round(
                trackHeight * (visibleCount / (float) totalCount)));
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) thumb.getLayoutParams();
        if (params.height != thumbHeight) {
            params.height = thumbHeight;
            thumb.setLayoutParams(params);
        }
        float progress = firstVisible / (float) Math.max(1, totalCount - visibleCount);
        thumb.setTranslationY(Math.round((trackHeight - thumbHeight) * progress));
    }

    private static final class ConversationRowHolder {
        final FrameLayout swipeWrapper;
        final LinearLayout item;
        final LinearLayout revealBackdrop;
        final FrameLayout avatar;
        final ImageView avatarPhoto;
        final TextView avatarInitial;
        final TextView address;
        final TextView preview;
        final LinearLayout verificationSlot;
        final TextView time;
        final LinearLayout statusRow;
        final TextView simBadge;
        final LinearLayout unreadPill;
        final RollingNumberView unreadCount;
        SmsModels.Conversation bound;

        ConversationRowHolder(
                FrameLayout swipeWrapper, LinearLayout item, LinearLayout revealBackdrop,
                FrameLayout avatar, ImageView avatarPhoto, TextView avatarInitial,
                TextView address, TextView preview, LinearLayout verificationSlot,
                TextView time, LinearLayout statusRow, TextView simBadge,
                LinearLayout unreadPill, RollingNumberView unreadCount) {
            this.swipeWrapper = swipeWrapper;
            this.item = item;
            this.revealBackdrop = revealBackdrop;
            this.avatar = avatar;
            this.avatarPhoto = avatarPhoto;
            this.avatarInitial = avatarInitial;
            this.address = address;
            this.preview = preview;
            this.verificationSlot = verificationSlot;
            this.time = time;
            this.statusRow = statusRow;
            this.simBadge = simBadge;
            this.unreadPill = unreadPill;
            this.unreadCount = unreadCount;
        }
    }

    private View bindConversationRow(View convertView, SmsModels.Conversation conversation) {
        ConversationRowHolder holder;
        if (convertView != null && convertView.getTag() instanceof ConversationRowHolder) {
            holder = (ConversationRowHolder) convertView.getTag();
        } else {
            holder = createConversationRowHolder();
        }
        holder.bound = conversation;

        Motion.cancelAll(holder.item);
        Motion.cancelAll(holder.revealBackdrop);
        holder.item.setTranslationX(0f);
        holder.revealBackdrop.setVisibility(View.INVISIBLE);
        holder.revealBackdrop.setAlpha(0f);

        int itemPadding = layoutProfile.inboxVerticalPaddingDp(
                typography.inboxItemVerticalPaddingDp());
        holder.item.setMinimumHeight(dp(layoutProfile.avatarSizeDp + 2 + itemPadding * 2));
        holder.item.setPadding(dp(12), dp(itemPadding), dp(12), dp(itemPadding));

        holder.avatar.setBackground(rounded(avatarColor(conversation.address()),
                layoutProfile.avatarSizeDp / 2));
        String primaryRecipient = conversation.recipients().isEmpty()
                ? conversation.address() : conversation.recipients().get(0);
        ContactIdentity identity = contactIdentities.get(primaryRecipient);
        String displayTitle = conversationDisplayTitle(
                conversation.recipients(), conversation.address());
        if (identity != null && identity.photo != null) {
            holder.avatarPhoto.setImageBitmap(identity.photo);
            holder.avatarPhoto.setVisibility(View.VISIBLE);
            holder.avatarInitial.setVisibility(View.GONE);
        } else {
            holder.avatarPhoto.setImageDrawable(null);
            holder.avatarPhoto.setVisibility(View.GONE);
            holder.avatarInitial.setText(initial(displayTitle));
            holder.avatarInitial.setVisibility(View.VISIBLE);
        }

        boolean hasUnread = conversation.unread() > 0;
        holder.address.setText(displayTitle);
        setInboxTextSize(holder.address, 18);
        holder.address.setTypeface(Typeface.DEFAULT, hasUnread ? Typeface.BOLD : Typeface.NORMAL);

        String previewText = conversation.origin() == null
                ? conversation.preview()
                : getString(
                        conversation.latestIsOutgoing()
                                ? R.string.origin_via_preview : R.string.origin_from_preview,
                        conversation.origin().displayLabel(this),
                        conversation.preview());
        holder.preview.setText(previewText);
        setInboxTextSize(holder.preview, 15);
        holder.preview.setTextColor(hasUnread ? palette.textSecondary : palette.textMuted);
        holder.preview.setLineSpacing(0, typography.inboxLineSpacingMultiplier());
        holder.preview.setTypeface(Typeface.DEFAULT, hasUnread ? Typeface.BOLD : Typeface.NORMAL);

        holder.verificationSlot.removeAllViews();
        VerificationAnnotationStore.Annotation verification =
                conversation.latestIsOutgoing() ? null : verificationAnnotations.resolve(
                        conversation.latestMessageId(), conversation.preview());
        if (verification != null) {
            holder.verificationSlot.addView(
                    verificationCard(verification, conversation.latestMessageId()));
            holder.verificationSlot.setVisibility(View.VISIBLE);
        } else {
            holder.verificationSlot.setVisibility(View.GONE);
        }

        holder.time.setText(inboxTime(conversation.date()));
        setInboxTextSize(holder.time, 13);
        holder.time.setTextColor(hasUnread ? palette.textSecondary : palette.textMuted);

        Integer slot = subscriptionSlots.get(conversation.subscriptionId());
        if (slot != null) {
            holder.simBadge.setText("SIM " + slot);
            setInboxTextSize(holder.simBadge, 9);
            holder.simBadge.setTextColor(slot == 1 ? palette.sim1Text : palette.sim2Text);
            holder.simBadge.setBackground(rounded(slot == 1
                    ? palette.sim1Surface : palette.sim2Surface, 6));
            holder.simBadge.setVisibility(View.VISIBLE);
        } else {
            holder.simBadge.setVisibility(View.GONE);
        }

        long stableId = conversationStableId(conversation);
        int unread = conversation.unread();
        Integer previousUnread = lastSeenUnreadCounts.put(stableId, unread);
        if (unread > 0) {
            String label = unread > 99 ? "99+" : String.valueOf(unread);
            if (previousUnread != null && previousUnread > 0 && previousUnread != unread) {
                String prevLabel = previousUnread > 99 ? "99+" : String.valueOf(previousUnread);
                holder.unreadCount.setInitialValue(previousUnread, prevLabel);
                holder.unreadCount.post(() -> holder.unreadCount.setValue(unread, label, true));
            } else {
                holder.unreadCount.setInitialValue(unread, label);
                if (previousUnread != null && previousUnread == 0) {
                    Motion.popIn(holder.unreadPill, 0.72f, 0f);
                }
            }
            holder.unreadPill.setContentDescription(getResources().getQuantityString(
                    R.plurals.unread_count_cd, unread, unread));
            holder.unreadPill.setVisibility(View.VISIBLE);
        } else {
            holder.unreadPill.setVisibility(View.GONE);
        }
        holder.statusRow.setVisibility(
                (slot != null || unread > 0) ? View.VISIBLE : View.GONE);
        return holder.swipeWrapper;
    }

    private ConversationRowHolder createConversationRowHolder() {
        LinearLayout item = row();
        item.setGravity(Gravity.TOP);
        item.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(18), dp(1)),
                dp(18), palette.ripple));

        FrameLayout avatar = new FrameLayout(this);
        ImageView photo = new ImageView(this);
        photo.setScaleType(ImageView.ScaleType.CENTER_CROP);
        photo.setClipToOutline(true);
        photo.setBackground(rounded(Color.TRANSPARENT, 28));
        photo.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
        photo.setVisibility(View.GONE);
        avatar.addView(photo, new FrameLayout.LayoutParams(
                dp(layoutProfile.avatarSizeDp), dp(layoutProfile.avatarSizeDp), Gravity.CENTER));
        TextView mark = text("", layoutProfile.avatarTextSp, Color.WHITE);
        mark.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        mark.setGravity(Gravity.CENTER);
        avatar.addView(mark, new FrameLayout.LayoutParams(
                dp(layoutProfile.avatarSizeDp), dp(layoutProfile.avatarSizeDp), Gravity.CENTER));
        LinearLayout.LayoutParams avatarParams = new LinearLayout.LayoutParams(
                dp(layoutProfile.avatarSizeDp), dp(layoutProfile.avatarSizeDp));
        avatarParams.setMargins(0, dp(1), 0, 0);
        item.addView(avatar, avatarParams);

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setPadding(dp(layoutProfile.copyStartPaddingDp), 0,
                dp(layoutProfile.copyEndPaddingDp), 0);
        TextView address = inboxText("", 18, palette.textPrimary);
        address.setSingleLine(true);
        address.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView preview = inboxText("", 15, palette.textMuted);
        preview.setMaxLines(2);
        preview.setEllipsize(android.text.TextUtils.TruncateAt.END);
        preview.setIncludeFontPadding(false);
        LinearLayout verificationSlot = new LinearLayout(this);
        verificationSlot.setOrientation(LinearLayout.VERTICAL);
        verificationSlot.setVisibility(View.GONE);
        copy.addView(address);
        copy.addView(preview);
        copy.addView(verificationSlot);
        item.addView(copy, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        LinearLayout meta = new LinearLayout(this);
        meta.setOrientation(LinearLayout.VERTICAL);
        meta.setGravity(Gravity.END | Gravity.TOP);
        TextView time = inboxText("", 13, palette.textMuted);
        time.setFontFeatureSettings("tnum");
        time.setGravity(Gravity.END);
        meta.addView(time);

        LinearLayout status = row();
        status.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        TextView sim = inboxText("", 9, palette.sim1Text);
        sim.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        sim.setGravity(Gravity.CENTER);
        sim.setPadding(dp(layoutProfile.simHorizontalPaddingDp), dp(2),
                dp(layoutProfile.simHorizontalPaddingDp), dp(2));
        sim.setVisibility(View.GONE);
        status.addView(sim, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(18)));

        LinearLayout badgePill = row();
        badgePill.setGravity(Gravity.CENTER);
        badgePill.setMinimumWidth(dp(18));
        badgePill.setPadding(dp(5), 0, dp(5), 0);
        badgePill.setBackground(rounded(palette.unreadDot, 9));
        RollingNumberView badgeCount = new RollingNumberView(this);
        badgeCount.setTextSizeSp(10.5f);
        badgeCount.setTextColor(Color.WHITE);
        badgeCount.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        badgePill.addView(badgeCount, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        badgePill.setVisibility(View.GONE);
        LinearLayout.LayoutParams badgeParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(18));
        badgeParams.setMargins(dp(4), 0, 0, 0);
        status.addView(badgePill, badgeParams);

        LinearLayout.LayoutParams statusParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        statusParams.setMargins(0, dp(7), 0, 0);
        meta.addView(status, statusParams);
        item.addView(meta, new LinearLayout.LayoutParams(
                dp(layoutProfile.metaWidthDp), ViewGroup.LayoutParams.WRAP_CONTENT));

        FrameLayout swipeWrapper = new FrameLayout(this);
        swipeWrapper.setClipChildren(false);
        swipeWrapper.setClipToPadding(false);

        LinearLayout revealBackdrop = row();
        revealBackdrop.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        revealBackdrop.setPadding(dp(16), 0, dp(20), 0);
        revealBackdrop.setBackground(rounded(palette.dangerSurface, 18));
        revealBackdrop.setVisibility(View.INVISIBLE);
        revealBackdrop.setAlpha(0f);

        LinearLayout revealContent = row();
        revealContent.setGravity(Gravity.CENTER_VERTICAL);
        ImageView trashIcon = new ImageView(this);
        trashIcon.setImageResource(android.R.drawable.ic_menu_delete);
        trashIcon.setColorFilter(palette.danger);
        trashIcon.setContentDescription(null);
        revealContent.addView(trashIcon, new LinearLayout.LayoutParams(dp(20), dp(20)));
        TextView trashLabel = text(getString(R.string.action_delete), 13, palette.danger);
        trashLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        trashLabel.setPadding(dp(4), 0, 0, 0);
        revealContent.addView(trashLabel);
        revealBackdrop.addView(revealContent, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        swipeWrapper.addView(revealBackdrop, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        ConversationRowHolder holder = new ConversationRowHolder(
                swipeWrapper, item, revealBackdrop, avatar, photo, mark,
                address, preview, verificationSlot, time, status, sim, badgePill, badgeCount);
        swipeWrapper.setTag(holder);

        item.setClickable(true);
        item.setLongClickable(true);
        item.setOnClickListener(v -> {
            if (holder.bound != null) showConversation(holder.bound);
        });
        item.setOnLongClickListener(v -> {
            if (holder.bound != null) confirmTrashConversation(holder.bound, null);
            return true;
        });
        SwipeToDeleteTouchHelper.attach(item, revealBackdrop, revealContent,
                resetRow -> {
                    if (holder.bound != null) confirmTrashConversation(holder.bound, resetRow);
                    else if (resetRow != null) resetRow.run();
                });

        swipeWrapper.addView(item, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return holder;
    }

    private View verificationCard(
            VerificationAnnotationStore.Annotation verification, long messageId) {
        LinearLayout card = row();
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding(dp(12), dp(5), dp(10), dp(5));
        final FluidRibbonDrawables.OtpRibbonDrawable ribbon =
                FluidRibbonDrawables.otpRibbonCard(palette, dp(11), dp(4), dp(1));
        card.setBackground(FluidRibbonDrawables.rippleWrap(ribbon, dp(11), palette.ripple));
        Motion.attachPressScale(card);
        ImageView icon = new ImageView(this);
        icon.setImageResource(R.drawable.ic_copy_code);
        icon.setColorFilter(palette.verificationText);
        icon.setContentDescription(getString(R.string.otp_copy_icon_cd));
        card.addView(icon, new LinearLayout.LayoutParams(dp(16), dp(16)));
        TextView code = text(verification.code(), 16, palette.verificationText);
        code.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        code.setFontFeatureSettings("tnum");
        code.setLetterSpacing(0.06f);
        code.setSingleLine(true);
        code.setPadding(dp(7), 0, 0, 0);
        card.addView(code);
        TextView copyHint = text(getString(R.string.action_copy), 11, palette.verificationText);
        copyHint.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        copyHint.setPadding(dp(7), 0, 0, 0);
        card.addView(copyHint);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(5), 0, 0);
        card.setLayoutParams(params);
        card.setContentDescription(getString(R.string.otp_card_cd, verification.code()));
        card.setOnClickListener(v -> copyVerificationCode(
                verification.code(), card, ribbon, copyHint));
        if (seenOtpMessageIds.add(messageId)) {
            Motion.popIn(card, 0.90f, dp(8));
        }
        return card;
    }

    private void copyVerificationCode(
            String code,
            View feedbackView,
            FluidRibbonDrawables.OtpRibbonDrawable ribbon,
            TextView hintView) {
        putVerificationCodeOnClipboard(code);
        Motion.performConfirm(feedbackView);
        ribbon.setCopiedState(feedbackView, true);
        if (hintView != null) {
            hintView.setText(R.string.action_copied);
            Motion.animateColor(hintView, "hint_color",
                    hintView.getCurrentTextColor(), palette.success, hintView::setTextColor);
        }
        Motion.pulse(feedbackView, Motion.Tier.SNAPPY);
        feedbackView.postDelayed(() -> {
            if (!feedbackView.isAttachedToWindow()) return;
            ribbon.setCopiedState(feedbackView, false);
            if (hintView != null) {
                hintView.setText(R.string.action_copy);
                Motion.animateColor(hintView, "hint_color",
                        hintView.getCurrentTextColor(), palette.verificationText,
                        hintView::setTextColor);
            }
        }, 1400L);
        Toast.makeText(this, R.string.otp_copied_toast, Toast.LENGTH_SHORT).show();
    }

    private void copyInlineVerificationCode(String code, TextView bubble,
            VerificationCodeSpan codeSpan) {
        putVerificationCodeOnClipboard(code);
        Motion.performConfirm(bubble);
        codeSpan.animateCopiedState(bubble, true);
        bubble.postDelayed(() -> {
            if (!bubble.isAttachedToWindow()) return;
            codeSpan.animateCopiedState(bubble, false);
        }, 900L);
        springCode(bubble, codeSpan);
        Toast.makeText(this, R.string.otp_copied_toast, Toast.LENGTH_SHORT).show();
    }

    private void putVerificationCodeOnClipboard(String code) {
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        clipboard.setPrimaryClip(CopyOtpReceiver.verificationCodeClip(this, code));
    }

    private void updateRootWaveHeight(int bodyDp) {
        currentWaveBodyHeightDp = bodyDp;
        if (rootHeaderWash != null) {
            rootHeaderWash.animateWaveBottomPx(root, statusBarTopInsetPx + dp(bodyDp));
        }
    }

    private void showComposer() {
        updateRootWaveHeight(78);
        showingTrash = false;
        selectedMessageIds.clear();
        stashInboxViews();
        currentAddress = "";
        currentRemoteOrigin = null;
        activeComposerBody = null;
        activeSendButton = null;
        root.removeAllViews();
        addConversationHeader(getString(R.string.composer_title));
        TextView recipientLabel = text(getString(R.string.composer_to_label), 13, palette.textSecondary);
        recipientLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        recipientLabel.setPadding(dp(4), dp(12), 0, dp(7));
        root.addView(recipientLabel);
        LinearLayout recipient = row();
        recipient.setGravity(Gravity.CENTER_VERTICAL);
        recipient.setPadding(dp(14), 0, dp(6), 0);
        final GradientDrawable recipientBg = FluidRibbonDrawables.borderedCard(
                palette.surfaceMuted, palette.border, dp(22), dp(1));
        recipient.setBackground(recipientBg);
        EditText address = new EditText(this);
        composerAddressInput = address;
        address.setHint(R.string.composer_recipient_hint);
        setConversationTextSize(address, 16);
        address.setTextColor(palette.textPrimary);
        address.setHintTextColor(palette.textMuted);
        address.setSingleLine(true);
        address.setPadding(dp(4), 0, dp(8), 0);
        address.setBackgroundColor(Color.TRANSPARENT);
        address.setInputType(android.text.InputType.TYPE_CLASS_PHONE);
        address.setMinHeight(dp(52));
        if (pendingComposerAddress != null && !pendingComposerAddress.isEmpty()) {
            address.setText(pendingComposerAddress);
            address.setSelection(pendingComposerAddress.length());
            pendingComposerAddress = null;
        }
        address.setOnFocusChangeListener((v, hasFocus) -> animateFocusStroke(address, recipientBg, hasFocus));
        recipient.addView(address, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        Button contacts = new Button(this);
        contacts.setText(R.string.composer_contacts_button);
        contacts.setTextSize(14);
        contacts.setTextColor(palette.accentText);
        contacts.setAllCaps(false);
        contacts.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(palette.accentSurface, 18), dp(18), palette.ripple));
        Motion.attachPressScale(contacts);
        contacts.setOnClickListener(v -> {
            Motion.performTick(v);
            openContactPicker();
        });
        contacts.setPadding(dp(12), 0, dp(12), 0);
        recipient.addView(contacts, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(38)));
        LinearLayout.LayoutParams recipientParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        recipientParams.setMargins(0, 0, 0, dp(16));
        root.addView(recipient, recipientParams);
        addComposer(address);
        animateScreenIn(1);
    }

    private void showInboxMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        menu.getMenu().add(0, 0, 0, R.string.app_name).setEnabled(false);
        menu.getMenu().add(0, MENU_CLOUD_SYNC, 1, R.string.menu_cloud_sync);
        menu.getMenu().add(0, MENU_TRASH, 2, R.string.menu_trash);
        menu.getMenu().add(0, MENU_LAUNCHER_ICON, 3, R.string.menu_launcher_icon);
        menu.getMenu().add(0, MENU_TYPOGRAPHY, 4, R.string.menu_typography);
        menu.getMenu().add(0, MENU_LANGUAGE, 5, R.string.menu_language);
        menu.getMenu().add(0, MENU_ADVANCED, 6, R.string.menu_advanced_settings);
        menu.getMenu().add(0, 0, 7, R.string.menu_inbox_auto_update).setEnabled(false);
        boolean isDefaultSms = isDefaultSmsApp();
        android.view.MenuItem defaultSmsItem = menu.getMenu().add(
                0, MENU_DEFAULT_SMS, 8,
                isDefaultSms ? R.string.menu_default_sms_enabled : R.string.menu_default_sms_disabled);
        defaultSmsItem.setEnabled(!isDefaultSms);
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case MENU_DEFAULT_SMS:
                    ensureSmsRole();
                    return true;
                case MENU_CLOUD_SYNC:
                    startActivity(new Intent(this, CloudSyncActivity.class));
                    return true;
                case MENU_TRASH:
                    showTrash();
                    return true;
                case MENU_LAUNCHER_ICON:
                    showLauncherIconChooser();
                    return true;
                case MENU_TYPOGRAPHY:
                    startActivity(new Intent(this, TypographySettingsActivity.class));
                    return true;
                case MENU_LANGUAGE:
                    AppLanguage.showPickerDialog(this, null);
                    return true;
                case MENU_ADVANCED:
                    startActivity(new Intent(this, AdvancedSettingsActivity.class));
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void showLauncherIconChooser() {
        LauncherIconManager.Style selected = LauncherIconManager.selected(this);
        LinearLayout choices = new LinearLayout(this);
        choices.setOrientation(LinearLayout.VERTICAL);
        choices.setPadding(dp(12), dp(4), dp(12), dp(8));
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.menu_launcher_icon)
                .setView(choices)
                .setNegativeButton(R.string.action_cancel, null)
                .create();
        for (LauncherIconManager.Style style : LauncherIconManager.Style.values()) {
            choices.addView(launcherIconChoice(style, selected, dialog),
                    new LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT, dp(82)));
        }
        dialog.show();
    }

    private View launcherIconChoice(
            LauncherIconManager.Style style,
            LauncherIconManager.Style selected,
            AlertDialog dialog) {
        boolean checked = style == selected;
        String styleTitle = style.title(this);
        String styleDesc = style.description(this);
        LinearLayout choice = row();
        choice.setPadding(dp(10), dp(8), dp(8), dp(8));
        choice.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(checked ? palette.surfaceSelected : Color.TRANSPARENT, 18),
                dp(18), palette.ripple));
        Motion.attachPressScale(choice);

        ImageView preview = new ImageView(this);
        preview.setImageResource(style.previewResource);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setContentDescription(null);
        if (checked) preview.setOnClickListener(v -> handleHiddenSettingsTap());
        choice.addView(preview, new LinearLayout.LayoutParams(dp(62), dp(62)));

        LinearLayout copy = new LinearLayout(this);
        copy.setOrientation(LinearLayout.VERTICAL);
        copy.setGravity(Gravity.CENTER_VERTICAL);
        copy.setPadding(dp(12), 0, dp(4), 0);
        TextView title = text(styleTitle, 16, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView description = text(styleDesc, 13, palette.textMuted);
        copy.addView(title);
        copy.addView(description);
        choice.addView(copy, new LinearLayout.LayoutParams(0, dp(64), 1));

        RadioButton radio = new RadioButton(this);
        radio.setChecked(checked);
        radio.setClickable(false);
        radio.setFocusable(false);
        choice.addView(radio, new LinearLayout.LayoutParams(dp(44), dp(62)));

        choice.setContentDescription(getString(
                checked ? R.string.icon_choice_selected_cd : R.string.icon_choice_cd,
                styleTitle, styleDesc));
        choice.setOnClickListener(v -> {
            Motion.performTick(v);
            if (!checked) {
                LauncherIconManager.select(this, style);
                Toast.makeText(this, getString(R.string.icon_switched_toast, styleTitle),
                        Toast.LENGTH_LONG).show();
            }
            dialog.dismiss();
        });
        return choice;
    }

    private void handleHiddenSettingsTap() {
        long now = System.currentTimeMillis();
        if (now - hiddenSettingsLastTapAt > 1_500L) hiddenSettingsTapCount = 0;
        hiddenSettingsLastTapAt = now;
        hiddenSettingsTapCount++;
        if (hiddenSettingsTapCount < 3) return;
        hiddenSettingsTapCount = 0;
        startActivity(new Intent(this, AdvancedSettingsActivity.class));
    }

    private void stashInboxViews() {
        if (currentAddress != null || root.getChildCount() == 0 || !cachedInboxViews.isEmpty()) return;
        captureInboxScrollPosition();
        while (root.getChildCount() > 0) {
            View child = root.getChildAt(0);
            root.removeViewAt(0);
            cachedInboxViews.add(child);
        }
    }

    private void captureInboxScrollPosition() {
        if (inboxList == null || inboxList.getCount() == 0) return;
        int position = inboxList.getFirstVisiblePosition();
        Object item = inboxList.getAdapter().getItem(position);
        View firstVisible = inboxList.getChildAt(0);
        if (!(item instanceof SmsModels.Conversation) || firstVisible == null) return;
        if (position == 0 && firstVisible.getTop() >= inboxList.getPaddingTop()) {
            // At the very top: stay there so newly arrived conversations remain visible
            // instead of pinning the old first row and pushing new rows off-screen.
            inboxScrollAnchorAddress = null;
            return;
        }
        inboxScrollAnchorAddress = ((SmsModels.Conversation) item).address();
        inboxScrollAnchorOffset = firstVisible.getTop() - inboxList.getPaddingTop();
    }

    private void restoreInboxScrollPosition(
            ListView list, List<SmsModels.Conversation> conversations) {
        if (inboxScrollAnchorAddress == null) return;
        for (int i = 0; i < conversations.size(); i++) {
            if (!inboxScrollAnchorAddress.equals(conversations.get(i).address())) continue;
            int position = i;
            int offset = inboxScrollAnchorOffset;
            list.post(() -> list.setSelectionFromTop(position, offset));
            return;
        }
    }

    private void prefetchRecentMessages(List<SmsModels.Conversation> conversations) {
        int count = Math.min(12, conversations.size());
        for (int i = 0; i < count; i++) {
            SmsModels.Conversation conversation = conversations.get(i);
            String key = cacheKey(conversation.threadId(), conversation.address());
            if (messageCache.containsKey(key)) continue;
            io.execute(() -> messageCache.putIfAbsent(key,
                    new SmsRepository(this).recentMessages(
                            conversation.threadId(), conversation.address(), MESSAGE_PAGE_SIZE)));
        }
    }

    private void renderMessages(
            LinearLayout container, ScrollView scroll, List<SmsModels.Message> values) {
        renderMessages(container, scroll, values, true);
    }

    private void renderMessages(LinearLayout container, ScrollView scroll,
            List<SmsModels.Message> values, boolean scrollToBottom) {
        loadedMessages = values;
        // A full page means the provider probably holds more history above it.
        hasOlderMessages = values.size() >= MESSAGE_PAGE_SIZE;
        int previousScrollY = scroll.getScrollY();
        container.removeAllViews();
        messageRows.clear();

        String threadKey = cacheKey(currentThreadId, currentAddress);
        Set<Long> seen = seenThreadMessageIds.get(threadKey);
        boolean firstRender = (seen == null);
        if (firstRender) {
            seen = new HashSet<>();
            seenThreadMessageIds.put(threadKey, seen);
        }
        boolean pendingSent = threadKey.equals(pendingSentConversationKey);
        if (pendingSent) pendingSentConversationKey = null;

        int newBubbleIndex = 0;
        View lastOutgoingBubble = null;
        boolean animatedAnySent = false;
        for (int i = 0; i < values.size(); i++) {
            SmsModels.Message message = values.get(i);
            boolean groupedWithPrev = i > 0 && sameBubbleGroup(values.get(i - 1), message);
            boolean groupedWithNext = i + 1 < values.size()
                    && sameBubbleGroup(message, values.get(i + 1));
            View bubble = messageBubble(message, groupedWithPrev, groupedWithNext);
            container.addView(bubble);
            boolean isNew = seen.add(message.id());
            if (!firstRender && isNew) {
                animateMessageBubble(bubble, message.isOutgoing(), Math.min(newBubbleIndex, 4) * 28L);
                newBubbleIndex++;
                if (message.isOutgoing()) animatedAnySent = true;
            }
            if (message.isOutgoing()) lastOutgoingBubble = bubble;
        }
        if (pendingSent && !animatedAnySent && lastOutgoingBubble != null) {
            animateMessageBubble(lastOutgoingBubble, true, 0L);
        }
        if (messageSelectionMode) refreshMessageSelectionUi();
        if (scrollToBottom) scroll.post(() -> {
            if (scroll == conversationScroll) scrollConversationToBottom();
        });
        else scroll.post(() -> scroll.scrollTo(0, previousScrollY));
    }

    private boolean isConversationNearBottom() {
        ScrollView scroll = conversationScroll;
        if (scroll == null || scroll.getChildCount() == 0) return true;
        int bottom = scroll.getChildAt(0).getHeight() - scroll.getHeight();
        return scroll.getScrollY() >= bottom - dp(OLDER_MESSAGES_TRIGGER_DP);
    }

    private void loadOlderMessages() {
        if (!hasOlderMessages || loadingOlderMessages || loadedMessages.isEmpty()) return;
        LinearLayout container = conversationMessages;
        ScrollView scroll = conversationScroll;
        String address = currentAddress;
        long threadId = currentThreadId;
        if (container == null || scroll == null || address == null || address.isBlank()) return;
        SmsModels.Message oldest = loadedMessages.get(0);
        loadingOlderMessages = true;
        TextView indicator = text(getString(R.string.conversation_loading_older), 13, palette.textMuted);
        indicator.setGravity(Gravity.CENTER);
        indicator.setPadding(0, dp(6), 0, dp(10));
        olderMessagesIndicator = indicator;
        container.addView(indicator, 0);
        io.execute(() -> {
            try {
                List<SmsModels.Message> page = new SmsRepository(this)
                        .messagesBefore(threadId, address, oldest, MESSAGE_PAGE_SIZE);
                runOnUiThread(() -> finishOlderMessages(indicator, page));
            } catch (RuntimeException error) {
                Log.w("CapsuleSMS", "Could not load the older message page", error);
                runOnUiThread(() -> finishOlderMessages(indicator, null));
            }
        });
    }

    private void finishOlderMessages(View indicator, List<SmsModels.Message> page) {
        if (indicator != olderMessagesIndicator || currentAddress == null || isDestroyed()) return;
        LinearLayout container = conversationMessages;
        View anchor = container.getChildAt(1);
        int anchorOffset = anchor.getTop() - conversationScroll.getScrollY();
        container.removeView(indicator);
        olderMessagesIndicator = null;
        loadingOlderMessages = false;
        if (page == null) {
            Toast.makeText(this, R.string.conversation_load_older_failed, Toast.LENGTH_SHORT).show();
        } else {
            hasOlderMessages = page.size() == MESSAGE_PAGE_SIZE;
            if (!page.isEmpty()) prependMessages(page);
        }
        restoreMessageAnchor(anchor, anchorOffset);
        if (refreshAfterOlderMessages) {
            refreshAfterOlderMessages = false;
            refreshInboxFromProvider();
        }
    }

    private void prependMessages(List<SmsModels.Message> page) {
        Set<Long> seen = seenThreadMessageIds.get(cacheKey(currentThreadId, currentAddress));
        for (int i = 0; i < page.size(); i++) {
            SmsModels.Message msg = page.get(i);
            if (seen != null) seen.add(msg.id());
            conversationMessages.addView(messageBubble(msg), i);
        }
        List<SmsModels.Message> merged = new ArrayList<>(page);
        merged.addAll(loadedMessages);
        loadedMessages = merged;
        messageCache.put(cacheKey(currentThreadId, currentAddress), merged);
        if (messageSelectionMode) refreshMessageSelectionUi();
    }

    private void restoreMessageAnchor(View anchor, int offset) {
        ScrollView scroll = conversationScroll;
        LinearLayout container = conversationMessages;
        container.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View view, int left, int top, int right,
                    int bottom, int oldLeft, int oldTop, int oldRight, int oldBottom) {
                view.removeOnLayoutChangeListener(this);
                if (scroll == conversationScroll && anchor.getParent() == container) {
                    scroll.scrollTo(0, anchor.getTop() - offset);
                }
            }
        });
    }

    private void showConversation(String address) {
        if (address == null || address.isBlank()) {
            showComposer();
            return;
        }
        updateRootWaveHeight(78);
        stashInboxViews();
        showingTrash = false;
        selectedMessageIds.clear();
        messageRows.clear();
        loadedMessages = List.of();
        hasOlderMessages = false;
        loadingOlderMessages = false;
        refreshAfterOlderMessages = false;
        olderMessagesIndicator = null;
        if (currentRecipients.isEmpty()) currentRecipients = List.of(address);
        // Seed metadata from already-loaded in-memory inbox conversations to avoid main-thread DB I/O.
        SmsModels.Conversation known = findCachedConversation(currentThreadId, address);
        if (currentThreadId <= 0 && known != null && known.threadId() > 0) {
            currentThreadId = known.threadId();
        }
        if (known != null && known.subscriptionId() != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
            selectedSubscriptionId = known.subscriptionId();
        }
        currentRemoteOrigin = known != null && known.origin() != null
                && known.origin().deviceId != null && known.origin().subscriptionId >= 0
                ? known.origin() : null;
        if (!remoteReplyOverridden) {
            useRemoteReply = currentRemoteOrigin != null;
        }
        currentAddress = address;
        activeComposerBody = null;
        composerAddressInput = null;
        activeSendButton = null;
        root.removeAllViews();
        addConversationHeader(conversationDisplayTitle(currentRecipients, address));
        FrameLayout scrollFrame = new FrameLayout(this);
        ScrollView scroll = new ScrollView(this);
        conversationScroll = scroll;
        scroll.setClipToPadding(false);
        scroll.setPadding(0, 0, dp(CONVERSATION_SCROLLBAR_GUTTER_DP), 0);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout messages = new LinearLayout(this);
        conversationMessages = messages;
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPadding(0, dp(12), 0, dp(18));
        scroll.addView(messages);
        scrollFrame.addView(scroll, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        View scrollbarThumb = new View(this);
        scrollbarThumb.setBackground(rounded(palette.scrollThumb, 2));
        scrollbarThumb.setElevation(dp(12));
        scrollbarThumb.setAlpha(0f);
        scrollbarThumb.setVisibility(View.INVISIBLE);
        FrameLayout.LayoutParams scrollbarParams = new FrameLayout.LayoutParams(
                dp(2), dp(44), Gravity.END | Gravity.TOP);
        scrollbarParams.setMargins(0, 0, dp(2), 0);
        scrollFrame.addView(scrollbarThumb, scrollbarParams);
        Runnable fadeScrollbar = () -> Motion.springAlpha(
                scrollbarThumb, 0f, Motion.Tier.SMOOTH,
                () -> scrollbarThumb.setVisibility(View.INVISIBLE));
        scroll.setOnScrollChangeListener((view, scrollX, scrollY, oldScrollX, oldScrollY) -> {
            if (scroll == conversationScroll && scrollY < oldScrollY
                    && scrollY < dp(OLDER_MESSAGES_TRIGGER_DP)) {
                loadOlderMessages();
            }
            scrollbarThumb.removeCallbacks(fadeScrollbar);
            Motion.cancel(scrollbarThumb, "alpha");
            if (!updateConversationScrollbar(scrollbarThumb, scroll)) return;
            scrollbarThumb.setVisibility(View.VISIBLE);
            scrollbarThumb.setAlpha(1f);
            scrollbarThumb.postDelayed(fadeScrollbar, 650L);
        });
        // Let messages use the physical screen width while keeping the header and composer aligned
        // to the normal root insets. The right padding remains a dedicated scrollbar safety zone.
        LinearLayout.LayoutParams scrollFrameParams = new LinearLayout.LayoutParams(
                getResources().getDisplayMetrics().widthPixels, 0, 1);
        scrollFrameParams.setMargins(-root.getPaddingLeft(), 0, 0, 0);
        root.addView(scrollFrame, scrollFrameParams);
        addComposer(null);
        animateScreenIn(1);

        long initialThreadId = currentThreadId;
        String initialCacheKey = cacheKey(initialThreadId, address);
        List<SmsModels.Message> cachedMessages = messageCache.get(initialCacheKey);
        if (cachedMessages != null) renderMessages(messages, scroll, cachedMessages);
        boolean canReadSms = checkSelfPermission(Manifest.permission.READ_SMS)
                == PackageManager.PERMISSION_GRANTED;
        io.execute(() -> {
            if (!canReadSms) return;
            SmsRepository repository = new SmsRepository(this);
            long resolvedThreadId = initialThreadId > 0
                    ? initialThreadId : repository.findThreadId(address);
            int latestSub = repository.latestSubscriptionId(resolvedThreadId, address);
            CloudMessageOriginStore.Origin resolvedOrigin = repository.latestCloudOrigin(address);
            repository.markRead(resolvedThreadId, address);
            SmsDeliverReceiver.cancelIncoming(this, address);
            String resolvedKey = cacheKey(resolvedThreadId, address);
            List<SmsModels.Message> values = cachedMessages != null && resolvedKey.equals(initialCacheKey)
                    ? null : repository.recentMessages(resolvedThreadId, address, MESSAGE_PAGE_SIZE);
            runOnUiThread(() -> {
                if (messages != conversationMessages || !address.equals(currentAddress)
                        || isFinishing() || isDestroyed()) return;
                if (resolvedThreadId > 0 && currentThreadId <= 0) {
                    currentThreadId = resolvedThreadId;
                }
                if (latestSub != SubscriptionManager.INVALID_SUBSCRIPTION_ID) {
                    selectedSubscriptionId = latestSub;
                }
                if (!sameOrigin(currentRemoteOrigin, resolvedOrigin)) {
                    currentRemoteOrigin = resolvedOrigin;
                    if (!remoteReplyOverridden) {
                        useRemoteReply = resolvedOrigin != null;
                    }
                    if (resolvedOrigin == null) {
                        useRemoteReply = false;
                    }
                }
                rebuildComposerRouteBar();
                if (values != null && (loadedMessages.isEmpty() || !resolvedKey.equals(initialCacheKey))) {
                    messageCache.put(resolvedKey, values);
                    renderMessages(messages, scroll, values);
                }
            });
        });
    }

    private SmsModels.Conversation findCachedConversation(long threadId, String address) {
        if (inboxConversations == null) return null;
        for (SmsModels.Conversation conversation : inboxConversations) {
            if (threadId > 0 && conversation.threadId() == threadId) return conversation;
            if (address != null && address.equals(conversation.address())) return conversation;
        }
        return null;
    }

    private void showConversation(SmsModels.Conversation conversation) {
        currentThreadId = conversation.threadId();
        currentRecipients = conversation.recipients();
        remoteReplyOverridden = false;
        showConversation(conversation.address());
    }

    private boolean updateConversationScrollbar(View thumb, ScrollView scroll) {
        View content = scroll.getChildAt(0);
        int trackHeight = scroll.getHeight();
        int contentHeight = content == null ? 0 : content.getHeight();
        if (trackHeight <= 0 || contentHeight <= trackHeight) {
            thumb.setVisibility(View.INVISIBLE);
            return false;
        }
        int thumbHeight = Math.max(dp(44), Math.round(
                trackHeight * (trackHeight / (float) contentHeight)));
        thumbHeight = Math.min(trackHeight, thumbHeight);
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) thumb.getLayoutParams();
        if (params.height != thumbHeight) {
            params.height = thumbHeight;
            thumb.setLayoutParams(params);
        }
        float progress = scroll.getScrollY()
                / (float) Math.max(1, contentHeight - trackHeight);
        thumb.setTranslationY(Math.round((trackHeight - thumbHeight) * progress));
        thumb.bringToFront();
        return true;
    }

    private String cacheKey(long threadId, String address) {
        return threadId > 0 ? "thread:" + threadId : "address:" + address;
    }

    private String conversationDisplayTitle(List<String> recipients, String fallback) {
        if (recipients == null || recipients.isEmpty()) return displayName(fallback);
        List<String> names = new ArrayList<>();
        for (String recipient : recipients) names.add(displayName(recipient));
        return String.join(getString(R.string.list_separator), names);
    }

    private void addConversationHeader(String titleText) {
        LinearLayout header = row();
        ImageButton back = new ImageButton(this);
        back.setImageResource(android.R.drawable.ic_menu_revert);
        back.setColorFilter(palette.textPrimary);
        back.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(
                        palette.searchFill, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(back);
        back.setContentDescription(getString(R.string.action_back));
        back.setOnClickListener(v -> {
            Motion.performTick(v);
            if (messageSelectionMode) clearMessageSelection();
            else { currentAddress = null; showInbox(); }
        });
        LinearLayout.LayoutParams backParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        backParams.setMargins(0, dp(6), 0, dp(6));
        header.addView(back, backParams);
        TextView select = text("☐", 24, palette.textPrimary);
        conversationSelect = select;
        select.setGravity(Gravity.CENTER);
        select.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(
                        palette.searchFill, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(select);
        select.setContentDescription(getString(R.string.conversation_select_cd));
        select.setOnClickListener(v -> {
            Motion.performTick(v);
            messageSelectionMode = !messageSelectionMode;
            if (!messageSelectionMode) selectedMessageIds.clear();
            refreshMessageSelectionUi();
            pulse(v);
        });
        LinearLayout.LayoutParams selectParams = new LinearLayout.LayoutParams(dp(44), dp(44));
        selectParams.setMargins(dp(8), dp(6), 0, dp(6));
        header.addView(select, selectParams);

        FrameLayout titleHost = new FrameLayout(this);
        titleHost.setPadding(dp(14), 0, 0, 0);
        TextView title = conversationText(titleText, 20, palette.textPrimary);
        conversationTitle = title;
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setMinHeight(dp(56));
        titleHost.addView(title, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL));

        RollingNumberView selTitle = new RollingNumberView(this);
        conversationSelectionTitle = selTitle;
        selTitle.setTextSizeSp(typography.conversationScaledSp(20));
        selTitle.setTextColor(palette.textPrimary);
        selTitle.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        selTitle.setInitialValue(0, getResources().getQuantityString(
                R.plurals.selected_messages_count, 0, 0));
        selTitle.setVisibility(View.GONE);
        titleHost.addView(selTitle, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                Gravity.CENTER_VERTICAL));

        header.addView(titleHost, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        ImageButton delete = new ImageButton(this);
        conversationDelete = delete;
        delete.setImageResource(android.R.drawable.ic_menu_delete);
        delete.setColorFilter(palette.danger);
        delete.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(palette.dangerSurface, 22), dp(22), palette.ripple));
        Motion.attachPressScale(delete);
        delete.setContentDescription(getString(R.string.conversation_delete_selected_cd));
        delete.setVisibility(View.GONE);
        delete.setOnClickListener(v -> {
            Motion.performTick(v);
            confirmTrashSelectedMessages();
        });
        header.addView(delete, new LinearLayout.LayoutParams(dp(44), dp(44)));
        root.addView(header);
    }

    @SuppressLint("ClickableViewAccessibility")
    private void addComposer(EditText addressInput) {
        refreshSimChoices();
        activeRouteBarAllowsRemote = (addressInput == null);
        if (!activeRouteBarAllowsRemote || currentRemoteOrigin == null) {
            useRemoteReply = false;
        }
        LinearLayout simSelector = row();
        activeRouteBar = simSelector;
        simSelector.setGravity(Gravity.CENTER_VERTICAL);
        simSelector.setPadding(0, 0, 0, dp(8));
        root.addView(simSelector);

        TextView attachments = text("", 13, palette.textSecondary);
        attachmentSummary = attachments;
        attachments.setPadding(dp(14), dp(8), dp(14), dp(8));
        attachments.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(palette.surfaceMuted, 14), dp(14), palette.ripple));
        Motion.attachPressScale(attachments);
        attachments.setOnClickListener(v -> {
            Motion.performTick(v);
            pendingAttachments.clear();
            updateAttachmentSummary();
        });
        root.addView(attachments, matchWrap(dp(4)));
        updateAttachmentSummary();

        LinearLayout composer = row();
        composer.setPadding(0, dp(8), 0, dp(4));
        ImageButton attach = new ImageButton(this);
        attachmentButton = attach;
        attach.setImageResource(android.R.drawable.ic_menu_add);
        attach.setColorFilter(palette.accentText);
        attach.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(attach);
        attach.setContentDescription(getString(R.string.composer_attach_cd));
        attach.setOnClickListener(v -> {
            Motion.performTick(v);
            openAttachmentPicker();
        });
        LinearLayout.LayoutParams attachParams = new LinearLayout.LayoutParams(dp(44), dp(48));
        attachParams.setMargins(0, 0, dp(8), 0);
        composer.addView(attach, attachParams);
        EditText body = new EditText(this);
        activeComposerBody = body;
        body.setHint(R.string.composer_body_hint);
        body.setMinHeight(dp(48));
        body.setMaxLines(5);
        setConversationTextSize(body, 16);
        body.setLineSpacing(0, typography.conversationLineSpacingMultiplier());
        body.setPadding(dp(18), dp(10), dp(18), dp(10));
        body.setTextColor(palette.textPrimary);
        body.setHintTextColor(palette.textMuted);
        final GradientDrawable bodyBg = FluidRibbonDrawables.borderedCard(
                palette.surface, palette.border, dp(24), dp(1));
        body.setBackground(bodyBg);
        if (pendingComposerDraft != null && !pendingComposerDraft.isEmpty()) {
            body.setText(pendingComposerDraft);
            body.setSelection(pendingComposerDraft.length());
            pendingComposerDraft = null;
        }
        body.setOnTouchListener((view, event) -> {
            if (event.getActionMasked() == android.view.MotionEvent.ACTION_DOWN
                    && !body.hasFocus()) body.requestFocus();
            return false;
        });
        body.setOnFocusChangeListener((view, hasFocus) -> {
            animateFocusStroke(body, bodyBg, hasFocus);
            if (hasFocus) return;
            body.postDelayed(() -> {
                if (body.hasFocus()) return;
                WindowInsets current = root.getRootWindowInsets();
                if (current == null || !current.isVisible(WindowInsets.Type.ime())) return;
                android.view.WindowInsetsController controller = root.getWindowInsetsController();
                if (controller != null) controller.hide(WindowInsets.Type.ime());
            }, 180L);
        });
        body.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updateSendReady();
            }
            @Override public void afterTextChanged(Editable s) {}
        });
        LinearLayout.LayoutParams bodyParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
        bodyParams.setMargins(0, 0, dp(10), 0);
        composer.addView(body, bodyParams);
        ImageButton send = new ImageButton(this);
        activeSendButton = send;
        send.setImageResource(android.R.drawable.ic_menu_send);
        send.setColorFilter(Color.WHITE);
        send.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.gradientPill(palette.accent, palette.accentEnd, dp(24)),
                dp(24), palette.rippleOnAccent));
        Motion.attachPressScale(send);
        send.setContentDescription(getString(R.string.action_send));
        send.setOnClickListener(v -> {
            String address = addressInput == null ? currentAddress : addressInput.getText().toString().trim();
            String message = body.getText().toString().trim();
            List<String> recipients = addressInput == null
                    ? currentRecipients : splitRecipients(address);
            boolean sendRemotely = addressInput == null && useRemoteReply && currentRemoteOrigin != null;
            CloudMessageOriginStore.Origin remoteRoute = currentRemoteOrigin;
            boolean useMms = !sendRemotely && (!pendingAttachments.isEmpty() || recipients.size() > 1);
            if (recipients.isEmpty() || (message.isBlank() && pendingAttachments.isEmpty())) {
                Motion.performTick(v);
                Toast.makeText(this, R.string.composer_missing_fields_toast, Toast.LENGTH_SHORT).show();
                return;
            }
            Motion.performConfirm(v);
            pulse(send);
            send.setEnabled(false);
            if (sendRemotely) {
                CloudSyncEngine.sendRemoteAsync(this, remoteRoute, address, message,
                        (success, error) -> runOnUiThread(() -> {
                            send.setEnabled(true);
                            if (error != null || !Boolean.TRUE.equals(success)) {
                                Toast.makeText(this, error == null
                                                ? getString(R.string.composer_remote_send_failed)
                                                : error.getMessage(),
                                        Toast.LENGTH_LONG).show();
                                return;
                            }
                            body.setText("");
                            updateSendReady();
                            Toast.makeText(this, getString(
                                            R.string.composer_remote_sent_toast,
                                            remoteRoute.displayLabel(this)),
                                    Toast.LENGTH_SHORT).show();
                            CloudSyncScheduler.scheduleImmediate(this);
                        }));
                return;
            }
            if (useMms) {
                List<SmsModels.Attachment> sendingAttachments =
                        new ArrayList<>(pendingAttachments);
                io.execute(() -> MmsSender.send(this, recipients, message,
                        sendingAttachments, selectedSubscriptionId, currentThreadId,
                        (success, result) -> runOnUiThread(() -> {
                            send.setEnabled(true);
                            Toast.makeText(this, result, success
                                    ? Toast.LENGTH_SHORT : Toast.LENGTH_LONG).show();
                            if (!success) return;
                            body.setText("");
                            pendingAttachments.clear();
                            updateAttachmentSummary();
                            pendingSentConversationKey = cacheKey(currentThreadId, address);
                            messageCache.remove(pendingSentConversationKey);
                            inboxConversations = null;
                            refreshInboxFromProvider();
                        })));
                return;
            }
            SmsSender.send(this, address, message, selectedSubscriptionId,
                    (success, result) -> runOnUiThread(() -> {
                send.setEnabled(true);
                Toast.makeText(this, result, Toast.LENGTH_SHORT).show();
                if (success) {
                    body.setText("");
                    updateSendReady();
                    pendingSentConversationKey = cacheKey(currentThreadId, address);
                    messageCache.remove(pendingSentConversationKey);
                    inboxConversations = null;
                    showConversation(address);
                }
            }));
        });
        composer.addView(send, new LinearLayout.LayoutParams(dp(48), dp(48)));
        rebuildComposerRouteBar();
        updateSendReady();
        root.addView(composer);
    }

    private void rebuildComposerRouteBar() {
        LinearLayout simSelector = activeRouteBar;
        if (simSelector == null) return;
        simSelector.removeAllViews();
        boolean hasRemote = activeRouteBarAllowsRemote && currentRemoteOrigin != null;
        if (!hasRemote) useRemoteReply = false;
        if (!hasRemote && simChoices.isEmpty()) {
            simSelector.setVisibility(View.GONE);
            if (attachmentButton != null) attachmentButton.setVisibility(View.VISIBLE);
            return;
        }
        simSelector.setVisibility(View.VISIBLE);
        TextView simLabel = text(getString(R.string.composer_route_label), 13, palette.textSecondary);
        simLabel.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        simLabel.setGravity(Gravity.CENTER_VERTICAL);
        simLabel.setPadding(0, 0, dp(8), 0);
        simSelector.addView(simLabel, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(44)));

        if (hasRemote) {
            CloudMessageOriginStore.Origin remoteRoute = currentRemoteOrigin;
            TextView route = text(
                    getString(R.string.composer_remote_route, remoteRoute.displayLabel(this)),
                    11, palette.textSecondary);
            route.setGravity(Gravity.CENTER);
            route.setMaxLines(2);
            route.setEllipsize(android.text.TextUtils.TruncateAt.END);
            route.setPadding(dp(6), dp(2), dp(6), dp(2));
            Motion.attachPressScale(route);
            styleRemoteRouteChoice(route, remoteRoute, useRemoteReply);
            route.setOnClickListener(v -> {
                Motion.performTick(v);
                useRemoteReply = true;
                remoteReplyOverridden = true;
                pendingAttachments.clear();
                updateAttachmentSummary();
                rebuildComposerRouteBar();
                pulse(route);
            });
            LinearLayout.LayoutParams routeParams = new LinearLayout.LayoutParams(0, dp(50), 1);
            routeParams.setMargins(0, 0, dp(6), 0);
            simSelector.addView(route, routeParams);
        }

        for (SimChoice choice : simChoices) {
            TextView card = simChoiceView(choice);
            LinearLayout.LayoutParams cardParams = new LinearLayout.LayoutParams(
                    0, dp(50), 1);
            cardParams.setMargins(0, 0, dp(6), 0);
            simSelector.addView(card, cardParams);
            card.setOnClickListener(v -> {
                Motion.performTick(v);
                useRemoteReply = false;
                remoteReplyOverridden = true;
                selectedSubscriptionId = choice.subscriptionId;
                rebuildComposerRouteBar();
                pulse(card);
            });
        }
        if (attachmentButton != null) {
            attachmentButton.setVisibility(useRemoteReply ? View.GONE : View.VISIBLE);
        }
    }

    private void styleRemoteRouteChoice(
            TextView view, CloudMessageOriginStore.Origin remoteRoute, boolean selected) {
        view.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        view.setTextColor(selected ? Color.WHITE : palette.textSecondary);
        GradientDrawable fill = rounded(selected ? palette.violet : palette.surfaceMuted, 16);
        view.setBackground(FluidRibbonDrawables.rippleWrap(
                fill, dp(16), selected ? palette.rippleOnAccent : palette.ripple));
        view.setContentDescription(getString(
                selected ? R.string.composer_remote_route_selected_cd
                        : R.string.composer_remote_route_unselected_cd,
                remoteRoute.displayLabel(this)));
    }

    private void scrollConversationToBottom() {
        ScrollView scroll = conversationScroll;
        if (scroll == null || scroll.getChildCount() == 0) return;
        View content = scroll.getChildAt(0);
        int bottom = Math.max(0, content.getHeight() - scroll.getHeight());
        scroll.scrollTo(0, bottom);
    }

    private boolean sameBubbleGroup(SmsModels.Message first, SmsModels.Message second) {
        return first.isOutgoing() == second.isOutgoing()
                && Math.abs(second.date() - first.date()) <= 5 * 60_000L;
    }

    private void updateSendReady() {
        ImageButton send = activeSendButton;
        if (send == null) return;
        boolean hasText = activeComposerBody != null
                && !activeComposerBody.getText().toString().trim().isEmpty();
        boolean ready = hasText || !pendingAttachments.isEmpty();
        float targetAlpha = ready ? 1f : 0.65f;
        Motion.springAlpha(send, targetAlpha, Motion.Tier.SNAPPY, null);
    }

    private View messageBubble(SmsModels.Message message) {
        return messageBubble(message, false, false);
    }

    private View messageBubble(
            SmsModels.Message message, boolean groupedWithPrev, boolean groupedWithNext) {
        LinearLayout line = row();
        messageRows.put(message.id(), line);
        line.setGravity(message.isOutgoing() ? Gravity.END : Gravity.START);
        line.setPadding(dp(MESSAGE_EDGE_MARGIN_DP), dp(groupedWithPrev ? 1 : 2),
                dp(MESSAGE_EDGE_MARGIN_DP), dp(groupedWithNext ? 1 : 2));
        line.setOnClickListener(v -> {
            if (!messageSelectionMode) return;
            if (!selectedMessageIds.add(message.id())) selectedMessageIds.remove(message.id());
            refreshMessageSelectionUi();
        });
        TextView bubble = conversationText(message.body(), 16,
                message.isOutgoing() ? Color.WHITE : palette.textPrimary);
        VerificationAnnotationStore.Annotation verification =
                message.isOutgoing() ? null
                        : verificationAnnotations.resolve(message.id(), message.body());
        bubble.setTextIsSelectable(true);
        decorateMessageText(bubble, message, verification);
        bubble.setMaxWidth(Math.round(getResources().getDisplayMetrics().widthPixels
                * MESSAGE_MAX_WIDTH_FRACTION));
        bubble.setLineSpacing(0, typography.conversationLineSpacingMultiplier());
        bubble.setPadding(dp(16), dp(11), dp(16), dp(11));
        float outer = dp(20);
        float tail = dp(6);
        float grouped = dp(8);
        boolean outgoing = message.isOutgoing();
        float[] radii = outgoing
                ? new float[] {
                        outer, outer,
                        groupedWithPrev ? grouped : outer, groupedWithPrev ? grouped : outer,
                        groupedWithNext ? grouped : tail, groupedWithNext ? grouped : tail,
                        outer, outer
                }
                : new float[] {
                        groupedWithPrev ? grouped : outer, groupedWithPrev ? grouped : outer,
                        outer, outer,
                        outer, outer,
                        groupedWithNext ? grouped : tail, groupedWithNext ? grouped : tail
                };
        Drawable bubbleBg = outgoing
                ? FluidRibbonDrawables.gradientBubble(palette.accent, palette.accentEnd, radii)
                : FluidRibbonDrawables.borderedBubble(
                        palette.messageIncoming, palette.border, radii, dp(1));
        bubble.setBackground(bubbleBg);
        LinearLayout stack = new LinearLayout(this);
        stack.setOrientation(LinearLayout.VERTICAL);
        stack.setGravity(outgoing ? Gravity.END : Gravity.START);
        if (!message.body().isBlank()) stack.addView(bubble);
        for (SmsModels.Attachment attachment : message.attachments()) {
            stack.addView(attachmentView(message, attachment));
        }
        if (message.origin() != null) {
            TextView origin = conversationText(
                    getString(outgoing ? R.string.origin_via_bubble : R.string.origin_from_bubble,
                            message.origin().displayLabel(this)),
                    11, palette.textMuted);
            origin.setPadding(dp(5), dp(2), dp(5), 0);
            stack.addView(origin);
        }
        if (outgoing && message.delivery() != SmsModels.Message.Delivery.NONE) {
            TextView status = conversationText(deliveryLabel(message.delivery()), 11,
                    message.delivery() == SmsModels.Message.Delivery.FAILED
                            ? palette.danger : palette.textMuted);
            status.setPadding(dp(5), dp(2), dp(5), 0);
            stack.addView(status);
        }
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        int topMargin = groupedWithPrev ? 1 : typography.bubbleVerticalMarginDp();
        int bottomMargin = groupedWithNext ? 1 : typography.bubbleVerticalMarginDp();
        params.setMargins(0, dp(topMargin), 0, dp(bottomMargin));
        line.addView(stack, params);
        styleMessageRow(line, message.id());
        return line;
    }

    private View attachmentView(SmsModels.Message message, SmsModels.Attachment attachment) {
        if (attachment.isImage()) {
            ImageView image = new ImageView(this);
            image.setScaleType(ImageView.ScaleType.CENTER_CROP);
            image.setImageResource(android.R.drawable.ic_menu_gallery);
            image.setClipToOutline(true);
            image.setOutlineProvider(ViewOutlineProvider.BACKGROUND);
            image.setBackground(rounded(palette.surfaceMuted, 16));
            Motion.attachPressScale(image);
            image.setContentDescription(getString(R.string.mms_image_attachment_cd, attachment.name()));
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(dp(210), dp(150));
            params.setMargins(0, dp(4), 0, dp(2));
            image.setLayoutParams(params);
            image.setOnClickListener(v -> openAttachment(message, attachment));
            io.execute(() -> {
                Bitmap bitmap = decodeAttachmentPreview(attachment.uri(), 720);
                if (bitmap != null) {
                    image.post(() -> {
                        image.setImageBitmap(bitmap);
                        if (motionEnabled()) {
                            image.setAlpha(0.35f);
                            image.setScaleX(0.97f);
                            image.setScaleY(0.97f);
                            Motion.springAlpha(image, 1f, Motion.Tier.SMOOTH, null);
                            Motion.springScale(image, 1f, Motion.Tier.SMOOTH);
                        } else {
                            image.setAlpha(1f);
                            image.setScaleX(1f);
                            image.setScaleY(1f);
                        }
                    });
                }
            });
            return image;
        }
        String kind = getString(attachment.isVideo() ? R.string.mms_kind_video
                : attachment.isAudio() ? R.string.mms_kind_audio : R.string.mms_kind_attachment);
        TextView file = conversationText(kind + " · " + attachment.name(), 14,
                message.isOutgoing() ? Color.WHITE : palette.textPrimary);
        file.setPadding(dp(14), dp(12), dp(14), dp(12));
        file.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(message.isOutgoing() ? palette.accent : palette.messageIncoming, 16),
                dp(16), message.isOutgoing() ? palette.rippleOnAccent : palette.ripple));
        Motion.attachPressScale(file);
        file.setOnClickListener(v -> openAttachment(message, attachment));
        return file;
    }

    private Bitmap decodeAttachmentPreview(Uri uri, int maxDimension) {
        try (InputStream bounds = getContentResolver().openInputStream(uri)) {
            if (bounds == null) return null;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeStream(bounds, null, options);
            int sample = 1;
            while (Math.max(options.outWidth, options.outHeight) / sample > maxDimension) sample *= 2;
            options.inJustDecodeBounds = false;
            options.inSampleSize = Math.max(1, sample);
            try (InputStream input = getContentResolver().openInputStream(uri)) {
                return input == null ? null : BitmapFactory.decodeStream(input, null, options);
            }
        } catch (Exception ignored) { return null; }
    }

    private void openAttachment(SmsModels.Message message, SmsModels.Attachment attachment) {
        if (messageSelectionMode) {
            toggleMessageSelection(message.id());
            return;
        }
        try {
            Intent open = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(attachment.uri(), attachment.mimeType())
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(open);
        } catch (RuntimeException error) {
            Toast.makeText(this, R.string.mms_no_viewer_toast, Toast.LENGTH_SHORT).show();
        }
    }

    private String deliveryLabel(SmsModels.Message.Delivery delivery) {
        if (delivery == SmsModels.Message.Delivery.SENDING) return getString(R.string.delivery_sending);
        if (delivery == SmsModels.Message.Delivery.DELIVERED) return getString(R.string.delivery_delivered);
        if (delivery == SmsModels.Message.Delivery.FAILED) return getString(R.string.delivery_failed);
        return getString(R.string.delivery_sent);
    }

    private boolean sameOrigin(
            CloudMessageOriginStore.Origin left, CloudMessageOriginStore.Origin right) {
        if (left == right) return true;
        if (left == null || right == null) return false;
        return java.util.Objects.equals(left.deviceId, right.deviceId)
                && java.util.Objects.equals(left.deviceName, right.deviceName)
                && left.subscriptionId == right.subscriptionId
                && java.util.Objects.equals(left.lineNumber, right.lineNumber)
                && left.simSlot == right.simSlot;
    }

    private void decorateMessageText(TextView bubble, SmsModels.Message message,
            VerificationAnnotationStore.Annotation verification) {
        String body = message.body();
        SpannableString styled = new SpannableString(body);
        boolean hasClickableSpan = false;
        if (verification != null) {
            String code = verification.code();
            int start;
            int end;
            if (verification.hasRange() && verification.end() <= body.length()) {
                start = verification.start();
                end = verification.end();
            } else {
                start = body.indexOf(code);
                end = start >= 0 ? start + code.length() : -1;
            }
            if (start >= 0 && end > start && end <= body.length()) {
                VerificationCodeSpan codeSpan = new VerificationCodeSpan();
                styled.setSpan(codeSpan, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                styled.setSpan(new ClickableSpan() {
                    @Override public void onClick(View widget) {
                        if (messageSelectionMode) {
                            toggleMessageSelection(message.id());
                            return;
                        }
                        copyInlineVerificationCode(code, bubble, codeSpan);
                    }

                    @Override public void updateDrawState(TextPaint paint) {
                        paint.setUnderlineText(false);
                    }
                }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                hasClickableSpan = true;
            }
        }

        Matcher matcher = Patterns.WEB_URL.matcher(body);
        while (matcher.find()) {
            int start = matcher.start();
            int end = trimUrlEnd(body, start, matcher.end());
            if (end <= start) continue;
            String url = body.substring(start, end);
            styled.setSpan(new ClickableSpan() {
                @Override public void onClick(View widget) {
                    if (messageSelectionMode) {
                        toggleMessageSelection(message.id());
                        return;
                    }
                    showLinkMenu(bubble, url);
                }

                @Override public void updateDrawState(TextPaint paint) {
                    paint.setColor(palette.accentText);
                    paint.setUnderlineText(true);
                }
            }, start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            hasClickableSpan = true;
        }

        bubble.setText(styled);
        if (hasClickableSpan) {
            bubble.setMovementMethod(LinkMovementMethod.getInstance());
            bubble.setHighlightColor(Color.argb(90, 110, 168, 255));
            bubble.setLinksClickable(true);
        }
    }

    private int trimUrlEnd(String body, int start, int end) {
        int validEnd = start;
        while (validEnd < end && isUrlCharacter(body.charAt(validEnd))) {
            validEnd++;
        }
        end = validEnd;
        while (end > start) {
            char last = body.charAt(end - 1);
            if (".:?)]}\"'".indexOf(last) < 0) break;
            end--;
        }
        return end;
    }

    private boolean isUrlCharacter(char value) {
        if (value > 0x7f || Character.isWhitespace(value)) return false;
        return Character.isLetterOrDigit(value)
                || ":/?#[]@.$&'()*+-_=~%".indexOf(value) >= 0;
    }

    private void showLinkMenu(TextView anchor, String rawUrl) {
        String url = rawUrl.matches("(?i)^[a-z][a-z0-9+.-]*://.*")
                ? rawUrl : "https://" + rawUrl;
        PopupMenu menu = new PopupMenu(this, anchor, Gravity.END);
        menu.getMenu().add(0, MENU_LINK_OPEN, 0, R.string.link_open_browser);
        menu.getMenu().add(0, MENU_LINK_COPY, 1, R.string.link_copy);
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == MENU_LINK_OPEN) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                } catch (RuntimeException error) {
                    Toast.makeText(this, R.string.link_no_app_toast, Toast.LENGTH_SHORT).show();
                }
            } else {
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                clipboard.setPrimaryClip(ClipData.newPlainText(
                        getString(R.string.link_clip_label), rawUrl));
                Toast.makeText(this, R.string.link_copied_toast, Toast.LENGTH_SHORT).show();
            }
            return true;
        });
        menu.show();
    }

    private void toggleMessageSelection(long messageId) {
        if (!selectedMessageIds.add(messageId)) selectedMessageIds.remove(messageId);
        refreshMessageSelectionUi();
    }

    private final class VerificationCodeSpan extends ReplacementSpan {
        private float scale = 1f;
        private int bgColor = palette.verificationSurface;
        private int textColor = palette.verificationText;

        void animateCopiedState(TextView bubble, boolean copied) {
            int targetBg = copied ? palette.successSurface : palette.verificationSurface;
            int targetText = copied ? palette.success : palette.verificationText;
            String keyBase = "otp_span_" + System.identityHashCode(this);
            Motion.animateColor(bubble, keyBase + "_bg", bgColor, targetBg, c -> {
                bgColor = c;
                bubble.invalidate();
            });
            Motion.animateColor(bubble, keyBase + "_fg", textColor, targetText, c -> {
                textColor = c;
                bubble.invalidate();
            });
        }

        @Override public int getSize(Paint paint, CharSequence text, int start, int end,
                Paint.FontMetricsInt metrics) {
            Paint codePaint = codePaint(paint);
            return Math.round(codePaint.measureText(text, start, end));
        }

        @Override public void draw(Canvas canvas, CharSequence text, int start, int end,
                float x, int top, int y, int bottom, Paint paint) {
            Paint codePaint = codePaint(paint);
            float width = codePaint.measureText(text, start, end);
            Paint.FontMetrics metrics = codePaint.getFontMetrics();
            float centerY = y + (metrics.ascent + metrics.descent) / 2f;
            float padding = codePaint.getTextSize() * 0.10f;
            Paint background = new Paint(Paint.ANTI_ALIAS_FLAG);
            background.setColor(bgColor);

            canvas.save();
            canvas.scale(scale, scale, x + width / 2f, centerY);
            canvas.drawRoundRect(x - padding, y + metrics.ascent - padding / 2f,
                    x + width + padding, y + metrics.descent + padding / 2f,
                    padding, padding, background);
            canvas.drawText(text, start, end, x, y, codePaint);
            canvas.restore();
        }

        private Paint codePaint(Paint source) {
            Paint result = new Paint(source);
            result.setColor(textColor);
            result.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
            return result;
        }
    }

    private void springCode(TextView bubble, VerificationCodeSpan codeSpan) {
        if (!motionEnabled()) return;
        String key = "otp_scale_" + System.identityHashCode(codeSpan);
        codeSpan.scale = 0.93f;
        Motion.springValue(
                bubble,
                key,
                0.93f,
                1f,
                2.0f,
                Motion.Tier.BOUNCY,
                0.001f,
                s -> {
                    codeSpan.scale = s;
                    bubble.invalidate();
                },
                () -> {
                    codeSpan.scale = 1f;
                    bubble.invalidate();
                });
    }

    private void refreshMessageSelectionUi() {
        if (conversationTitle != null && conversationSelectionTitle != null) {
            if (messageSelectionMode) {
                boolean justEntered = conversationSelectionTitle.getVisibility() != View.VISIBLE;
                conversationTitle.setVisibility(View.GONE);
                conversationSelectionTitle.setVisibility(View.VISIBLE);
                int count = selectedMessageIds.size();
                String selectedLabel = getResources().getQuantityString(
                        R.plurals.selected_messages_count, count, count);
                if (justEntered) {
                    conversationSelectionTitle.setInitialValue(count, selectedLabel);
                    Motion.popIn(conversationSelectionTitle, 0.96f, 0f);
                } else {
                    conversationSelectionTitle.setValue(count, selectedLabel, true);
                }
            } else {
                conversationSelectionTitle.setVisibility(View.GONE);
                conversationTitle.setVisibility(View.VISIBLE);
                conversationTitle.setText(conversationDisplayTitle(currentRecipients, currentAddress));
            }
        }
        if (conversationSelect != null) {
            conversationSelect.setText(messageSelectionMode ? "☑" : "☐");
            int targetColor = messageSelectionMode ? palette.accentText : palette.textPrimary;
            Motion.animateColor(conversationSelect, "sel_icon",
                    conversationSelect.getCurrentTextColor(), targetColor,
                    conversationSelect::setTextColor);
            conversationSelect.setContentDescription(getString(messageSelectionMode
                    ? R.string.conversation_exit_select_cd : R.string.conversation_select_cd));
        }
        if (conversationDelete != null) {
            boolean shouldShow = !selectedMessageIds.isEmpty();
            boolean wasHidden = conversationDelete.getVisibility() != View.VISIBLE;
            if (shouldShow && wasHidden) {
                conversationDelete.setVisibility(View.VISIBLE);
                Motion.popIn(conversationDelete, 0.78f, 0f);
            } else if (!shouldShow && !wasHidden) {
                if (motionEnabled()) {
                    Motion.springScale(conversationDelete, 0.78f, Motion.Tier.SNAPPY);
                    Motion.springAlpha(conversationDelete, 0f, Motion.Tier.SNAPPY, () -> {
                        if (selectedMessageIds.isEmpty()) {
                            conversationDelete.setVisibility(View.GONE);
                            conversationDelete.setAlpha(1f);
                            conversationDelete.setScaleX(1f);
                            conversationDelete.setScaleY(1f);
                        }
                    });
                } else {
                    conversationDelete.setVisibility(View.GONE);
                }
            }
        }
        for (Map.Entry<Long, View> entry : messageRows.entrySet()) {
            styleMessageRow(entry.getValue(), entry.getKey());
        }
    }

    private void styleMessageRow(View row, long messageId) {
        boolean selected = selectedMessageIds.contains(messageId);
        int targetColor = selected ? palette.surfaceSelected : Color.TRANSPARENT;
        GradientDrawable bg;
        Integer previousColor = null;
        if (row.getBackground() instanceof GradientDrawable) {
            bg = (GradientDrawable) row.getBackground();
            if (row.getTag() instanceof Integer) previousColor = (Integer) row.getTag();
        } else {
            bg = rounded(targetColor, 18);
            row.setBackground(bg);
        }
        if (previousColor != null && previousColor != targetColor) {
            Motion.animateColor(row, "row_sel", previousColor, targetColor, bg::setColor);
        } else {
            bg.setColor(targetColor);
        }
        row.setTag(targetColor);
        row.setContentDescription(getString(selected ? R.string.message_row_selected_cd
                : messageSelectionMode ? R.string.message_row_selectable_cd
                        : R.string.message_row_normal_cd));
    }

    private void clearMessageSelection() {
        messageSelectionMode = false;
        selectedMessageIds.clear();
        refreshMessageSelectionUi();
    }

    private void confirmTrashSelectedMessages() {
        int count = selectedMessageIds.size();
        if (count == 0) return;
        boolean includesMms = false;
        for (long id : selectedMessageIds) if (id < 0) includesMms = true;
        new AlertDialog.Builder(this)
                .setTitle(R.string.trash_confirm_title)
                .setMessage(getResources().getQuantityString(
                        includesMms ? R.plurals.trash_confirm_selected_with_mms
                                : R.plurals.trash_confirm_selected_sms,
                        count, count))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.trash_action_move, (dialog, which) -> moveSelectedMessagesToTrash())
                .show();
    }

    private void moveSelectedMessagesToTrash() {
        Set<Long> ids = new LinkedHashSet<>(selectedMessageIds);
        String address = currentAddress;
        long threadId = currentThreadId;
        if (conversationDelete != null) conversationDelete.setEnabled(false);
        io.execute(() -> {
            SmsRepository repository = new SmsRepository(this);
            int moved = repository.moveToTrash(this, ids) + repository.deleteSelectedMms(ids);
            List<SmsModels.Message> remaining = repository.recentMessages(threadId, address, MESSAGE_PAGE_SIZE);
            messageCache.put(cacheKey(threadId, address), remaining);
            inboxConversations = null;
            cachedInboxViews.clear();
            runOnUiThread(() -> {
                selectedMessageIds.clear();
                Toast.makeText(this, moved == ids.size()
                                ? getString(R.string.trash_moved_toast)
                                : getResources().getQuantityString(
                                        R.plurals.trash_moved_partial, moved, moved),
                        Toast.LENGTH_SHORT).show();
                if (remaining.isEmpty()) showInbox(); else showConversation(address);
            });
        });
    }

    private void confirmTrashConversation(
            SmsModels.Conversation conversation, Runnable onDismissRestore) {
        String title = conversationDisplayTitle(conversation.recipients(), conversation.address());
        boolean[] confirmed = {false};
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(getString(R.string.trash_conversation_title, title))
                .setMessage(R.string.trash_conversation_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.trash_action_move, (d, which) -> {
                    confirmed[0] = true;
                    io.execute(() -> {
                        int moved = new SmsRepository(this)
                                .moveConversationToTrash(this, conversation.threadId(),
                                        conversation.address());
                        messageCache.remove(cacheKey(
                                conversation.threadId(), conversation.address()));
                        inboxConversations = null;
                        cachedInboxViews.clear();
                        runOnUiThread(() -> {
                            Toast.makeText(this, moved > 0
                                            ? R.string.trash_conversation_moved_toast
                                            : R.string.trash_delete_failed_toast,
                                    Toast.LENGTH_SHORT).show();
                            showInbox();
                        });
                    });
                })
                .create();
        dialog.setOnDismissListener(d -> {
            if (!confirmed[0] && onDismissRestore != null) {
                onDismissRestore.run();
            }
        });
        dialog.show();
    }

    private void showTrash() {
        updateRootWaveHeight(78);
        if (!showingTrash) stashInboxViews();
        showingTrash = true;
        currentAddress = null;
        activeComposerBody = null;
        composerAddressInput = null;
        activeRouteBar = null;
        activeSendButton = null;
        inboxFrame = null;
        root.removeAllViews();

        LinearLayout header = row();
        header.setPadding(0, dp(6), 0, dp(8));
        ImageButton back = new ImageButton(this);
        back.setImageResource(android.R.drawable.ic_menu_revert);
        back.setColorFilter(palette.textPrimary);
        back.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(
                        palette.searchFill, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(back);
        back.setContentDescription(getString(R.string.trash_back_cd));
        back.setOnClickListener(v -> {
            Motion.performTick(v);
            showInbox();
        });
        header.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
        TextView title = text(getString(R.string.trash_title), 21, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(14), 0, 0, 0);
        header.addView(title, new LinearLayout.LayoutParams(0, dp(52), 1));
        ImageButton settings = new ImageButton(this);
        settings.setImageResource(android.R.drawable.ic_menu_preferences);
        settings.setColorFilter(palette.textPrimary);
        settings.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(
                        palette.searchFill, palette.border, dp(22), dp(1)),
                dp(22), palette.ripple));
        Motion.attachPressScale(settings);
        settings.setContentDescription(getString(R.string.trash_settings_cd));
        settings.setOnClickListener(v -> {
            Motion.performTick(v);
            showTrashSettings();
        });
        header.addView(settings, new LinearLayout.LayoutParams(dp(44), dp(44)));
        root.addView(header);

        TextView summary = text(getString(R.string.trash_loading_summary), 13, palette.textMuted);
        summary.setPadding(dp(4), 0, 0, dp(10));
        root.addView(summary);

        List<TrashStore.Entry> entries = new ArrayList<>();
        BaseAdapter adapter = new BaseAdapter() {
            @Override public boolean hasStableIds() { return true; }
            @Override public int getCount() { return entries.size(); }
            @Override public TrashStore.Entry getItem(int position) { return entries.get(position); }
            @Override public long getItemId(int position) {
                return entries.get(position).trashId().hashCode();
            }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                return bindTrashRow(convertView, getItem(position));
            }
        };
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        TextView empty = text(getString(R.string.trash_loading_empty), 17, palette.textMuted);
        empty.setGravity(Gravity.CENTER);
        FrameLayout content = new FrameLayout(this);
        content.addView(empty, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        list.setEmptyView(empty);
        content.addView(list, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(content, matchMatch());
        animateScreenIn(1);

        io.execute(() -> {
            TrashStore store = new TrashStore(this);
            store.purgeExpired();
            int retention = store.retentionDays();
            List<TrashStore.Entry> loaded = store.all();
            runOnUiThread(() -> {
                if (!showingTrash || isFinishing() || isDestroyed()) return;
                summary.setText(retention == 0
                        ? getString(R.string.trash_retention_forever)
                        : getResources().getQuantityString(
                                R.plurals.trash_retention_summary, retention, retention));
                empty.setText(R.string.trash_empty);
                entries.clear();
                entries.addAll(loaded);
                adapter.notifyDataSetChanged();
            });
        });
    }

    private static final class TrashRowHolder {
        final LinearLayout wrapper;
        final TextView address;
        final TextView body;
        final TextView meta;
        TrashStore.Entry bound;

        TrashRowHolder(LinearLayout wrapper, TextView address, TextView body, TextView meta) {
            this.wrapper = wrapper;
            this.address = address;
            this.body = body;
            this.meta = meta;
        }
    }

    private View bindTrashRow(View convertView, TrashStore.Entry entry) {
        TrashRowHolder holder;
        if (convertView != null && convertView.getTag() instanceof TrashRowHolder) {
            holder = (TrashRowHolder) convertView.getTag();
        } else {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(16), dp(13), dp(16), dp(13));
            row.setBackground(FluidRibbonDrawables.rippleWrap(
                    FluidRibbonDrawables.borderedCard(palette.surface, palette.border, dp(18), dp(1)),
                    dp(18), palette.ripple));
            Motion.attachPressScale(row);
            TextView address = text("", 16, palette.textPrimary);
            address.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
            address.setSingleLine(true);
            address.setEllipsize(android.text.TextUtils.TruncateAt.END);
            TextView body = text("", 15, palette.textSecondary);
            body.setMaxLines(3);
            body.setEllipsize(android.text.TextUtils.TruncateAt.END);
            body.setPadding(0, dp(5), 0, dp(7));
            TextView meta = text("", 12, palette.textMuted);
            meta.setFontFeatureSettings("tnum");
            row.addView(address);
            row.addView(body);
            row.addView(meta);
            row.setContentDescription(getString(R.string.trash_row_cd));
            LinearLayout wrapper = new LinearLayout(this);
            wrapper.setPadding(0, dp(5), 0, dp(5));
            wrapper.addView(row, new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
            holder = new TrashRowHolder(wrapper, address, body, meta);
            wrapper.setTag(holder);
            row.setOnClickListener(v -> {
                if (holder.bound != null) showTrashEntryOptions(holder.bound);
            });
        }
        holder.bound = entry;
        String resolvedAddress = entry.address() == null || entry.address().isBlank()
                ? getString(R.string.unknown_number) : displayName(entry.address());
        holder.address.setText(getString(
                entry.isOutgoing() ? R.string.trash_row_to : R.string.trash_row_from,
                resolvedAddress));
        holder.body.setText(entry.body());
        String formattedDate = DateUtils.formatDateTime(
                this, entry.date(),
                DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_ABBREV_MONTH | DateUtils.FORMAT_SHOW_TIME);
        String metaText = getString(R.string.trash_row_meta, formattedDate);
        Integer slot = subscriptionSlots.get(entry.subscriptionId());
        if (slot != null) metaText += "  ·  SIM " + slot;
        holder.meta.setText(metaText);
        return holder.wrapper;
    }

    private void showTrashEntryOptions(TrashStore.Entry entry) {
        String title = entry.address() == null || entry.address().isBlank()
                ? getString(R.string.unknown_number) : displayName(entry.address());
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setItems(new String[]{
                        getString(R.string.trash_action_restore),
                        getString(R.string.trash_action_permanent_delete)
                }, (dialog, which) -> {
                    if (which == 0) restoreTrashEntry(entry);
                    else confirmPermanentlyDelete(entry);
                })
                .setNegativeButton(R.string.action_cancel, null)
                .show();
    }

    private void restoreTrashEntry(TrashStore.Entry entry) {
        io.execute(() -> {
            boolean restored = new TrashStore(this).restore(entry.trashId());
            if (restored) {
                long threadId = new SmsRepository(this).findThreadId(entry.address());
                messageCache.remove(cacheKey(threadId, entry.address()));
                messageCache.remove(cacheKey(-1L, entry.address()));
                SmsRepository.notifySmsChanged(this);
            }
            inboxConversations = null;
            cachedInboxViews.clear();
            runOnUiThread(() -> {
                Toast.makeText(this, restored
                                ? R.string.trash_restored_toast
                                : R.string.trash_restore_failed_toast,
                        Toast.LENGTH_SHORT).show();
                showTrash();
            });
        });
    }

    private void confirmPermanentlyDelete(TrashStore.Entry entry) {
        new AlertDialog.Builder(this)
                .setTitle(R.string.trash_permanent_delete_title)
                .setMessage(R.string.trash_permanent_delete_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.trash_action_permanent_delete, (dialog, which) -> io.execute(() -> {
                    new TrashStore(this).remove(entry.trashId());
                    runOnUiThread(() -> {
                        if (showingTrash && !isFinishing() && !isDestroyed()) showTrash();
                    });
                }))
                .show();
    }

    private void showTrashSettings() {
        int[] days = {7, 30, 90, 0};
        String[] labels = {
                getResources().getQuantityString(R.plurals.trash_retention_days_option, 7, 7),
                getResources().getQuantityString(R.plurals.trash_retention_days_default, 30, 30),
                getResources().getQuantityString(R.plurals.trash_retention_days_option, 90, 90),
                getString(R.string.trash_retention_forever_option)
        };
        int current = new TrashStore(this).retentionDays();
        int selected = 1;
        for (int i = 0; i < days.length; i++) if (days[i] == current) selected = i;
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(R.string.trash_retention_dialog_title)
                .setSingleChoiceItems(labels, selected, null)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.action_save, null)
                .create();
        dialog.setOnShowListener(ignored -> dialog.getButton(AlertDialog.BUTTON_POSITIVE)
                .setOnClickListener(v -> {
                    int position = dialog.getListView().getCheckedItemPosition();
                    int chosenDays = days[position];
                    dialog.dismiss();
                    io.execute(() -> {
                        new TrashStore(this).setRetentionDays(chosenDays);
                        runOnUiThread(() -> {
                            if (showingTrash && !isFinishing() && !isDestroyed()) showTrash();
                        });
                    });
                }));
        dialog.show();
    }

    private boolean motionEnabled() {
        return Motion.isEnabled(this);
    }

    private void animateScreenIn(int direction) {
        Motion.cancelAll(root);
        if (!motionEnabled()) {
            root.setAlpha(1f);
            root.setTranslationX(0f);
            return;
        }
        root.setAlpha(0.84f);
        root.setTranslationX(dp(12) * direction);
        Motion.springAlpha(root, 1f, Motion.Tier.SMOOTH, null);
        Motion.springTranslationX(root, 0f, Motion.Tier.SMOOTH, 0f, null);
    }

    private void animateMessageBubble(View bubble, boolean outgoing, long delay) {
        if (!motionEnabled()) return;
        bubble.setAlpha(0f);
        bubble.setTranslationY(dp(outgoing ? 14 : 22));
        bubble.setScaleX(outgoing ? 0.93f : 0.94f);
        bubble.setScaleY(outgoing ? 0.93f : 0.94f);
        Runnable run = () -> {
            if (outgoing) {
                // Sent message bubble: subtle restrained spring bounce-back
                Motion.springAlpha(bubble, 1f, Motion.Tier.SNAPPY, null);
                Motion.springTranslationY(bubble, 0f, Motion.Tier.SMOOTH, (float) -dp(80), null);
                Motion.springScale(bubble, 1f, Motion.Tier.SNAPPY, 0.9f, null);
            } else {
                // New incoming message bubble: bounces in from bottom with Bouncy tier
                Motion.springAlpha(bubble, 1f, Motion.Tier.SMOOTH, null);
                Motion.springTranslationY(bubble, 0f, Motion.Tier.BOUNCY, 0f, null);
                Motion.springScale(bubble, 1f, Motion.Tier.BOUNCY, 0.4f, null);
            }
        };
        if (delay > 0L) {
            bubble.postDelayed(run, delay);
        } else {
            run.run();
        }
    }

    private void pulse(View view) {
        Motion.pulse(view, Motion.Tier.SNAPPY);
    }

    private void animateFocusStroke(View owner, GradientDrawable bg, boolean hasFocus) {
        int from = hasFocus ? palette.border : palette.borderFocus;
        int to = hasFocus ? palette.borderFocus : palette.border;
        int strokePx = dp(hasFocus ? 2 : 1);
        Motion.animateColor(owner, "focus_border", from, to, c -> bg.setStroke(strokePx, c));
    }

    private long conversationStableId(SmsModels.Conversation conversation) {
        if (conversation.threadId() > 0L) return conversation.threadId();
        return conversation.address() != null ? conversation.address().hashCode() : 0L;
    }

    private boolean isDefaultSmsApp() {
        RoleManager roles = getSystemService(RoleManager.class);
        return roles.isRoleAvailable(RoleManager.ROLE_SMS) && roles.isRoleHeld(RoleManager.ROLE_SMS);
    }

    private String inboxTime(long timestamp) {
        long now = System.currentTimeMillis();
        if (DateUtils.isToday(timestamp)) {
            return DateFormat.getTimeFormat(this).format(new java.util.Date(timestamp));
        }
        if (now - timestamp < DateUtils.WEEK_IN_MILLIS) {
            return DateFormat.format("EEE", timestamp).toString();
        }
        String pattern = DateFormat.getBestDateTimePattern(Locale.getDefault(), "Md");
        return DateFormat.format(pattern, timestamp).toString();
    }

    private void refreshInboxFromProvider() {
        if (checkSelfPermission(Manifest.permission.READ_SMS) != PackageManager.PERMISSION_GRANTED) return;
        int generation = ++providerRefreshGeneration;
        String openAddress = currentAddress;
        long openThreadId = currentThreadId;
        int openLoadedCount = loadedMessages.size();
        int openMessageLimit = Math.max(MESSAGE_PAGE_SIZE, openLoadedCount + 1);
        LinearLayout openContainer = conversationMessages;
        Set<String> knownContactsSnapshot = new HashSet<>(contactIdentities.keySet());
        io.execute(() -> {
            SmsRepository repository = new SmsRepository(this);
            List<SmsModels.Conversation> conversations = repository.conversations();
            List<SmsModels.Message> openMessages = null;
            if (openAddress != null && !openAddress.isBlank()) {
                repository.markRead(openThreadId, openAddress);
                SmsDeliverReceiver.cancelIncoming(this, openAddress);
                openMessages = repository.recentMessages(openThreadId, openAddress, openMessageLimit);
            }
            saveInboxSnapshot(conversations);
            int limit = Math.min(MAX_CONTACTS_TO_RESOLVE, conversations.size());
            Map<String, ContactIdentity> newContacts = loadContactIdentities(
                    conversations.subList(0, limit), knownContactsSnapshot);
            List<SmsModels.Message> refreshedOpenMessages = openMessages;
            runOnUiThread(() -> {
                if (generation != providerRefreshGeneration) return;
                boolean contactsChanged = mergeContactIdentities(newContacts);
                boolean changed = !sameConversations(inboxConversations, conversations)
                        || contactsChanged;
                inboxConversations = conversations;
                cachedInboxViews.clear();
                if (refreshedOpenMessages != null && openAddress.equals(currentAddress)
                        && openThreadId == currentThreadId && openContainer == conversationMessages
                        && conversationMessages != null && conversationScroll != null) {
                    if (loadingOlderMessages) {
                        refreshAfterOlderMessages = true;
                        return;
                    }
                    if (loadedMessages.size() > openMessageLimit) {
                        refreshInboxFromProvider();
                        return;
                    }
                    messageCache.put(cacheKey(openThreadId, openAddress), refreshedOpenMessages);
                    renderMessages(conversationMessages, conversationScroll, refreshedOpenMessages,
                            isConversationNearBottom());
                    hasOlderMessages = refreshedOpenMessages.size() == openMessageLimit;
                    return;
                }
                if (changed && currentAddress == null && inboxFrame != null) {
                    refreshSubscriptionSlots();
                    renderConversationFrame(conversations);
                }
                prefetchRecentMessages(conversations);
            });
        });
    }

    private void openContactPicker() {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.READ_CONTACTS}, REQUEST_PERMISSIONS);
            return;
        }
        Intent pick = new Intent(Intent.ACTION_PICK, ContactsContract.CommonDataKinds.Phone.CONTENT_URI);
        startActivityForResult(pick, REQUEST_CONTACT);
    }

    private void openAttachmentPicker() {
        Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
                .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
                        "image/*", "video/*", "audio/*"
                });
        startActivityForResult(pick, REQUEST_ATTACHMENTS);
    }

    private void receiveSelectedAttachments(Intent data) {
        List<Uri> values = new ArrayList<>();
        ClipData clip = data.getClipData();
        if (clip != null) {
            for (int i = 0; i < clip.getItemCount(); i++) values.add(clip.getItemAt(i).getUri());
        } else if (data.getData() != null) values.add(data.getData());
        for (Uri uri : values) {
            if (uri == null || pendingAttachments.size() >= 10) break;
            try {
                getContentResolver().takePersistableUriPermission(
                        uri, Intent.FLAG_GRANT_READ_URI_PERMISSION);
            } catch (SecurityException ignored) {}
            String mime = getContentResolver().getType(uri);
            String name = null;
            long size = 0L;
            try (android.database.Cursor cursor = getContentResolver().query(
                    uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE},
                    null, null, null)) {
                if (cursor != null && cursor.moveToFirst()) {
                    name = cursor.getString(0);
                    if (!cursor.isNull(1)) size = cursor.getLong(1);
                }
            } catch (RuntimeException ignored) {}
            SmsModels.Attachment attachment = new SmsModels.Attachment(
                    uri, mime,
                    name == null || name.isBlank()
                            ? getString(R.string.mms_attachment_default_name) : name,
                    size);
            boolean duplicate = false;
            for (SmsModels.Attachment existing : pendingAttachments) {
                if (existing.uri().equals(uri)) duplicate = true;
            }
            if (!duplicate) pendingAttachments.add(attachment);
        }
        updateAttachmentSummary();
        if (values.size() > 10) {
            Toast.makeText(this, R.string.mms_max_attachments_toast, Toast.LENGTH_SHORT).show();
        }
    }

    private void updateAttachmentSummary() {
        if (attachmentSummary == null) {
            updateSendReady();
            return;
        }
        if (pendingAttachments.isEmpty()) {
            attachmentSummary.setText("");
            if (attachmentSummary.getVisibility() == View.VISIBLE && motionEnabled()) {
                Motion.springAlpha(attachmentSummary, 0f, Motion.Tier.SNAPPY, () -> {
                    if (pendingAttachments.isEmpty()) {
                        attachmentSummary.setVisibility(View.GONE);
                        attachmentSummary.setAlpha(1f);
                    }
                });
            } else {
                attachmentSummary.setVisibility(View.GONE);
            }
            if (attachmentButton != null) {
                attachmentButton.setContentDescription(getString(R.string.composer_attach_cd));
            }
            updateSendReady();
            return;
        }
        long total = 0L;
        List<String> names = new ArrayList<>();
        for (SmsModels.Attachment attachment : pendingAttachments) {
            total += attachment.size();
            names.add(attachment.name());
        }
        String size = total >= 1024 * 1024
                ? String.format(Locale.getDefault(), "%.1f MB", total / 1048576f)
                : Math.max(1L, total / 1024L) + " KB";
        boolean wasHidden = attachmentSummary.getVisibility() != View.VISIBLE;
        int count = pendingAttachments.size();
        String countLabel = getResources().getQuantityString(
                R.plurals.mms_attachment_count, count, count);
        attachmentSummary.setText(getString(
                R.string.mms_attachments_summary_format,
                countLabel, size, String.join(getString(R.string.list_separator), names)));
        attachmentSummary.setVisibility(View.VISIBLE);
        if (wasHidden) {
            Motion.popIn(attachmentSummary, 0.95f, dp(6));
        }
        if (attachmentButton != null) {
            attachmentButton.setContentDescription(getResources().getQuantityString(
                    R.plurals.mms_attachments_add_more_cd, count, count));
        }
        updateSendReady();
    }

    private List<String> splitRecipients(String raw) {
        List<String> result = new ArrayList<>();
        if (raw == null) return result;
        for (String value : raw.split("[,，;；\\n]+")) {
            String recipient = value.trim();
            if (!recipient.isBlank() && !result.contains(recipient)) result.add(recipient);
        }
        return result;
    }

    private void fillRecipientFromContact(Uri uri) {
        if (uri == null || composerAddressInput == null) return;
        String[] projection = {
                ContactsContract.CommonDataKinds.Phone.NUMBER,
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME
        };
        try (android.database.Cursor cursor = getContentResolver().query(
                uri, projection, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String number = cursor.getString(0);
                String name = cursor.getString(1);
                composerAddressInput.setText(number);
                composerAddressInput.setSelection(number == null ? 0 : number.length());
                if (name != null && !name.isBlank()) composerAddressInput.setContentDescription(
                        getString(R.string.composer_recipient_contact_cd, name, number));
            }
        } catch (SecurityException ignored) {
            Toast.makeText(this, R.string.permission_contacts_required, Toast.LENGTH_SHORT).show();
        }
    }

    private TextView simChoiceView(SimChoice choice) {
        TextView card = text("SIM " + choice.slot + "\n" + choice.number, 11,
                palette.textSecondary);
        card.setFontFeatureSettings("tnum");
        card.setGravity(Gravity.CENTER);
        card.setMaxLines(2);
        card.setEllipsize(android.text.TextUtils.TruncateAt.END);
        card.setPadding(dp(6), dp(2), dp(6), dp(2));
        card.setTag(choice);
        Motion.attachPressScale(card);
        styleSimChoice(card, choice);
        return card;
    }

    private void styleSimChoice(TextView card, SimChoice choice) {
        boolean selected = !useRemoteReply && choice.subscriptionId == selectedSubscriptionId;
        int targetText = selected ? Color.WHITE : palette.textSecondary;
        int targetBg = selected
                ? (choice.slot == 1 ? palette.accent : palette.violet)
                : palette.surfaceMuted;
        card.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        GradientDrawable fill = rounded(targetBg, 16);
        card.setBackground(FluidRibbonDrawables.rippleWrap(
                fill, dp(16), selected ? palette.rippleOnAccent : palette.ripple));
        int prevText = card.getCurrentTextColor();
        if (prevText != targetText && card.isAttachedToWindow()) {
            int fromBg = selected
                    ? palette.surfaceMuted
                    : (choice.slot == 1 ? palette.accent : palette.violet);
            Motion.animateColor(card, "sim_text", prevText, targetText, card::setTextColor);
            Motion.animateColor(card, "sim_bg", fromBg, targetBg, fill::setColor);
        } else {
            card.setTextColor(targetText);
        }
        card.setContentDescription(getString(
                selected ? R.string.composer_sim_choice_selected_cd
                        : R.string.composer_sim_choice_cd,
                choice.slot, choice.number));
    }

    static String resolveSimLabel(
            String phoneNumber, CharSequence displayName, CharSequence carrierName, int slot) {
        if (phoneNumber != null && !phoneNumber.isBlank()) return phoneNumber.trim();
        if (displayName != null && !displayName.toString().isBlank()) {
            return displayName.toString().trim();
        }
        if (carrierName != null && !carrierName.toString().isBlank()) {
            return carrierName.toString().trim();
        }
        return "SIM " + slot;
    }

    private void refreshSimChoices() {
        subscriptionSlots.clear();
        simChoices.clear();
        if (checkSelfPermission(Manifest.permission.READ_PHONE_STATE)
                != PackageManager.PERMISSION_GRANTED) return;
        try {
            SubscriptionManager manager = getSystemService(SubscriptionManager.class);
            List<SubscriptionInfo> active = manager.getActiveSubscriptionInfoList();
            if (active == null) return;
            boolean selectedStillActive = false;
            for (SubscriptionInfo info : active) {
                int slot = info.getSimSlotIndex();
                if (slot < 0) continue;
                int subscriptionId = info.getSubscriptionId();
                subscriptionSlots.put(subscriptionId, slot + 1);
                String provided = null;
                if (checkSelfPermission(Manifest.permission.READ_PHONE_NUMBERS)
                        == PackageManager.PERMISSION_GRANTED) {
                    provided = manager.getPhoneNumber(subscriptionId);
                }
                String label = resolveSimLabel(
                        provided, info.getDisplayName(), info.getCarrierName(), slot + 1);
                simChoices.add(new SimChoice(subscriptionId, slot + 1, label));
                if (subscriptionId == selectedSubscriptionId) selectedStillActive = true;
            }
            simChoices.sort((left, right) -> Integer.compare(left.slot, right.slot));
            if (!selectedStillActive && !simChoices.isEmpty()) {
                int systemDefault = SubscriptionManager.getDefaultSmsSubscriptionId();
                selectedSubscriptionId = simChoices.get(0).subscriptionId;
                for (SimChoice choice : simChoices) {
                    if (choice.subscriptionId == systemDefault) selectedSubscriptionId = systemDefault;
                }
            }
        } catch (SecurityException ignored) {}
    }

    private void refreshSubscriptionSlots() {
        refreshSimChoices();
    }

    private Map<String, ContactIdentity> loadContactIdentities(
            List<SmsModels.Conversation> conversations, Set<String> skipAddresses) {
        Map<String, ContactIdentity> result = new HashMap<>();
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            return result;
        }
        for (SmsModels.Conversation conversation : conversations) {
            for (String address : conversation.recipients()) {
                if (!looksLikePhoneNumber(address) || result.containsKey(address)
                        || (skipAddresses != null && skipAddresses.contains(address))) {
                    continue;
                }
                Uri lookup = Uri.withAppendedPath(
                        ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(address));
                String[] projection = {
                        ContactsContract.PhoneLookup.DISPLAY_NAME,
                        ContactsContract.PhoneLookup.PHOTO_URI
                };
                try (android.database.Cursor cursor = getContentResolver().query(
                        lookup, projection, null, null, null)) {
                    if (cursor == null || !cursor.moveToFirst()) continue;
                    String name = cursor.getString(0);
                    String photoUri = cursor.getString(1);
                    Bitmap photo = loadContactPhoto(photoUri);
                    result.put(address, new ContactIdentity(name, photo));
                } catch (SecurityException ignored) {
                    return new HashMap<>();
                }
            }
        }
        return result;
    }

    private Bitmap loadContactPhoto(String photoUri) {
        if (photoUri == null || photoUri.isBlank()) return null;
        try (InputStream stream = getContentResolver().openInputStream(Uri.parse(photoUri))) {
            return stream == null ? null : BitmapFactory.decodeStream(stream);
        } catch (Exception ignored) {
            return null;
        }
    }

    private boolean looksLikePhoneNumber(String address) {
        if (address == null || address.isBlank()) return false;
        int digits = 0;
        for (int i = 0; i < address.length(); i++) {
            char value = address.charAt(i);
            if (Character.isDigit(value)) digits++;
            else if (value != '+' && value != ' ' && value != '-' && value != '(' && value != ')') {
                return false;
            }
        }
        return digits >= 3;
    }

    private String displayName(String address) {
        ContactIdentity identity = contactIdentities.get(address);
        return identity == null || identity.name == null || identity.name.isBlank()
                ? address : identity.name;
    }

    private static final class ContactIdentity {
        final String name;
        final Bitmap photo;

        ContactIdentity(String name, Bitmap photo) {
            this.name = name;
            this.photo = photo;
        }
    }

    private static final class SimChoice {
        final int subscriptionId;
        final int slot;
        final String number;

        SimChoice(int subscriptionId, int slot, String number) {
            this.subscriptionId = subscriptionId;
            this.slot = slot;
            this.number = number;
        }
    }

    private int avatarColor(String key) {
        int hash = key == null ? 0 : key.hashCode();
        return palette.avatar(hash);
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private LinearLayout row() {
        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.HORIZONTAL);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private TextView inboxText(String value, float baseSp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        setInboxTextSize(view, baseSp);
        view.setTextColor(color);
        return view;
    }

    private TextView conversationText(String value, float baseSp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        setConversationTextSize(view, baseSp);
        view.setTextColor(color);
        return view;
    }

    private void setInboxTextSize(TextView view, float baseSp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, typography.inboxScaledSp(baseSp));
    }

    private void setConversationTextSize(TextView view, float baseSp) {
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP,
                typography.conversationScaledSp(baseSp));
    }

    private Button pillButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setAllCaps(false);
        button.setBackgroundColor(palette.accent);
        return button;
    }

    private LinearLayout.LayoutParams matchWrap(int topMargin) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, topMargin, 0, 0);
        return params;
    }

    private LinearLayout.LayoutParams matchMatch() {
        return new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1);
    }

    private String initial(String address) {
        return address == null || address.isBlank() ? "?" : address.substring(0, 1).toUpperCase(Locale.getDefault());
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(backCallback);
        io.shutdownNow();
        super.onDestroy();
    }
}
