package io.github.venompool888.capsulesms.sync;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.google.mlkit.vision.barcode.common.Barcode;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanner;
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions;
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning;

import io.github.venompool888.capsulesms.FluidRibbonDrawables;
import io.github.venompool888.capsulesms.R;
import io.github.venompool888.capsulesms.UiPalette;
import io.github.venompool888.capsulesms.ui.motion.Motion;

import java.text.DateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class CloudSyncActivity extends Activity {
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Set<String> pushTo = new HashSet<>();
    private final Set<String> receiveFrom = new HashSet<>();
    private final Set<String> allowRemoteSendFrom = new HashSet<>();
    private final List<View> connectControls = new ArrayList<>();
    private final List<Switch> routeSwitches = new ArrayList<>();
    private final List<TextView> routeErrors = new ArrayList<>();

    private UiPalette palette;
    private LinearLayout content;
    private ScrollView scrollView;
    private ProgressBar progress;
    private int activeOperations;

    private EditText serverInput;
    private EditText usernameInput;
    private EditText passwordInput;
    private EditText enrollmentInput;
    private Button connectButton;
    private TextView formError;
    private boolean useEnrollmentCode = true;
    private boolean connectBusy;

    private CloudSyncEngine.DeviceState lastState;
    private Exception lastError;
    private View statusDot;
    private TextView statusText;
    private TextView statusHint;
    private Button syncButton;
    private Button refreshButton;
    private Button disconnectButton;
    private boolean requestInFlight;
    private boolean savingRoutes;
    private boolean bindingSwitch;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        palette = UiPalette.from(this);
        palette.applySystemBars(this);
        renderShell();
        renderCurrentState();
    }

    @Override protected void onResume() {
        super.onResume();
        CloudSyncConfig config = new CloudSyncConfig(this);
        if (config.isConnected()) {
            refreshDevices(false);
        } else if (config.hasStoredConnection()) {
            renderStoredConnectionIssue(config);
        }
    }

    private void renderShell() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setClipToPadding(false);
        root.setBackgroundColor(palette.background);

        TextView title = text(
                getString(R.string.header_back_format, getString(R.string.cloud_sync_title)),
                24, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setMinHeight(dp(56));
        title.setPadding(dp(4), 0, dp(8), 0);
        title.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(Color.TRANSPARENT, 14), dp(14), palette.ripple));
        Motion.attachPressScale(title);
        title.setOnClickListener(v -> {
            Motion.performTick(v);
            finish();
        });
        root.addView(title, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progress.setIndeterminate(true);
        progress.setVisibility(View.GONE);
        if (progress.getIndeterminateDrawable() != null) {
            progress.getIndeterminateDrawable().setTint(palette.accent);
        }
        root.addView(progress, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(2)));

        scrollView = new ScrollView(this);
        scrollView.setFillViewport(true);
        scrollView.setVerticalScrollBarEnabled(false);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, dp(4), 0, dp(28));
        scrollView.addView(content);
        root.addView(scrollView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        applyWindowInsets(root);
        setContentView(root);
        root.requestApplyInsets();
    }

    private void applyWindowInsets(View root) {
        final int horizontal = dp(18);
        final int top = dp(8);
        final int bottom = dp(8);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            Insets bars = insets.getInsets(
                    WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            boolean keyboardVisible = insets.isVisible(WindowInsets.Type.ime());
            int bottomInset = keyboardVisible
                    ? Math.max(bars.bottom, ime.bottom) : bars.bottom;
            view.setPadding(
                    horizontal + bars.left,
                    top + bars.top,
                    horizontal + bars.right,
                    bottom + bottomInset);
            return insets;
        });
        root.setPadding(horizontal, top, horizontal, bottom);
    }

    private void renderCurrentState() {
        CloudSyncConfig config = new CloudSyncConfig(this);
        if (config.isConnected()) {
            lastError = null;
            refreshDevices(false);
        } else if (config.hasStoredConnection()) {
            renderStoredConnectionIssue(config);
        } else {
            renderConnectForm();
        }
    }

    private void renderStoredConnectionIssue(CloudSyncConfig config) {
        String reason = config.lastError();
        if (reason == null || reason.isBlank()) {
            reason = getString(config.isAuthRevoked()
                    ? R.string.cloud_stored_revoked_fallback
                    : R.string.cloud_stored_token_fallback);
        }
        renderLoadError(new IllegalStateException(reason));
    }

    private void renderConnectForm() {
        content.removeAllViews();
        resetTransientState();
        lastState = null;
        statusDot = null;
        statusText = null;
        statusHint = null;
        syncButton = null;
        refreshButton = null;
        disconnectButton = null;
        routeSwitches.clear();
        routeErrors.clear();
        connectControls.clear();

        String server = currentText(serverInput);
        String username = currentText(usernameInput);
        String password = currentText(passwordInput);
        String code = currentText(enrollmentInput);

        TextView intro = text(getString(R.string.cloud_connect_intro), 13, palette.textMuted);
        intro.setLineSpacing(0, 1.2f);
        intro.setPadding(dp(4), 0, dp(4), dp(2));
        content.addView(intro);

        addSectionTitle(getString(R.string.cloud_section_connect));
        LinearLayout card = card();

        card.addView(fieldLabel(getString(R.string.cloud_field_server)));
        serverInput = input(getString(R.string.cloud_field_server_hint), false);
        serverInput.setText(server);
        card.addView(serverInput, inputParams());
        connectControls.add(serverInput);

        card.addView(fieldLabel(getString(R.string.cloud_field_mode)), topParams(16));
        card.addView(modeSelector(), heightParams(42, 8));

        if (useEnrollmentCode) {
            card.addView(fieldLabel(getString(R.string.cloud_field_code)), topParams(16));
            LinearLayout codeRow = row();
            enrollmentInput = input(getString(R.string.cloud_field_code_hint), false);
            enrollmentInput.setText(code);
            codeRow.addView(enrollmentInput, new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            Button scanButton = secondaryButton(getString(R.string.cloud_scan_qr));
            scanButton.setTextSize(13);
            scanButton.setOnClickListener(v -> scanEnrollment());
            LinearLayout.LayoutParams scanParams = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
            scanParams.setMargins(dp(8), 0, 0, 0);
            codeRow.addView(scanButton, scanParams);
            card.addView(codeRow, heightParams(48, 8));
            connectControls.add(enrollmentInput);
            connectControls.add(scanButton);
        } else {
            card.addView(fieldLabel(getString(R.string.cloud_field_username)), topParams(16));
            usernameInput = input(getString(R.string.cloud_field_username_hint), false);
            usernameInput.setText(username);
            card.addView(usernameInput, inputParams());
            connectControls.add(usernameInput);

            card.addView(fieldLabel(getString(R.string.cloud_field_password)), topParams(14));
            passwordInput = input(getString(R.string.cloud_field_password), true);
            passwordInput.setText(password);
            card.addView(passwordInput, inputParams());
            connectControls.add(passwordInput);
        }

        connectButton = primaryButton(getString(R.string.cloud_action_connect));
        connectButton.setOnClickListener(v -> connectRequested());
        card.addView(connectButton, heightParams(50, 20));

        content.addView(card, fieldParams());

        formError = errorBanner();
        content.addView(formError, fieldParams());

        TextView note = text(getString(R.string.cloud_http_note), 12,
                palette.textMuted);
        note.setPadding(dp(4), dp(2), dp(4), 0);
        content.addView(note);
        animateContentIn();
    }

    private LinearLayout modeSelector() {
        LinearLayout box = row();
        box.setPadding(dp(4), dp(4), dp(4), dp(4));
        box.setBackground(rounded(palette.surfaceMuted, 14));

        TextView codeTab = modeTab(getString(R.string.cloud_mode_code), useEnrollmentCode);
        TextView accountTab = modeTab(getString(R.string.cloud_mode_account), !useEnrollmentCode);
        codeTab.setOnClickListener(v -> {
            if (connectBusy || useEnrollmentCode) return;
            Motion.performTick(v);
            useEnrollmentCode = true;
            renderConnectForm();
        });
        accountTab.setOnClickListener(v -> {
            if (connectBusy || !useEnrollmentCode) return;
            Motion.performTick(v);
            useEnrollmentCode = false;
            renderConnectForm();
        });
        box.addView(codeTab, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams accountParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        accountParams.setMargins(dp(4), 0, 0, 0);
        box.addView(accountTab, accountParams);
        connectControls.add(codeTab);
        connectControls.add(accountTab);
        return box;
    }

    private TextView modeTab(String label, boolean selected) {
        TextView tab = text(label, 14,
                selected ? Color.WHITE : palette.textSecondary);
        tab.setGravity(Gravity.CENTER);
        tab.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        tab.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(selected ? palette.accent : Color.TRANSPARENT, 11),
                dp(11), selected ? palette.rippleOnAccent : palette.ripple));
        Motion.attachPressScale(tab);
        tab.setContentDescription(getString(R.string.cloud_mode_tab_cd, label));
        return tab;
    }

    private void connectRequested() {
        String server;
        try {
            server = CloudSyncApi.normalizeServerForRuntime(this, serverInput.getText().toString());
        } catch (Exception error) {
            showFormError(error);
            return;
        }
        if (server.regionMatches(true, 0, "http://", 0, 7)) {
            new AlertDialog.Builder(this)
                    .setTitle(R.string.cloud_http_dialog_title)
                    .setMessage(R.string.cloud_http_dialog_message)
                    .setNegativeButton(R.string.action_cancel, null)
                    .setPositiveButton(R.string.action_continue, (dialog, which) -> performConnect(server))
                    .show();
        } else {
            performConnect(server);
        }
    }

    private void performConnect(String server) {
        if (connectBusy) return;
        String username = useEnrollmentCode ? "" : currentText(usernameInput).trim();
        String password = useEnrollmentCode ? "" : currentText(passwordInput);
        String code = useEnrollmentCode ? currentText(enrollmentInput).trim() : "";
        if (useEnrollmentCode && code.isEmpty()) {
            showFormError(getString(R.string.cloud_error_missing_code));
            return;
        }
        if (!useEnrollmentCode && (username.isEmpty() || password.isEmpty())) {
            showFormError(getString(R.string.cloud_error_missing_credentials));
            return;
        }
        setConnectBusy(true);
        beginOperation();
        io.execute(() -> {
            try {
                CloudSyncEngine.DeviceState state = CloudSyncEngine.connect(
                        this, server, username, password, code);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setConnectBusy(false);
                    endOperation();
                    if (passwordInput != null) passwordInput.setText("");
                    if (enrollmentInput != null) enrollmentInput.setText("");
                    lastError = null;
                    renderDevices(state);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    setConnectBusy(false);
                    endOperation();
                    if (new CloudSyncConfig(this).isConnected()) {
                        if (passwordInput != null) passwordInput.setText("");
                        renderLoadError(error);
                    } else {
                        showFormError(error);
                    }
                });
            }
        });
    }

    private void setConnectBusy(boolean busy) {
        connectBusy = busy;
        if (connectButton != null) {
            connectButton.setEnabled(!busy);
            connectButton.setText(busy
                    ? R.string.cloud_action_connecting : R.string.cloud_action_connect);
            Motion.springAlpha(connectButton, busy ? 0.6f : 1f, Motion.Tier.SNAPPY, null);
        }
        for (View control : connectControls) control.setEnabled(!busy);
        if (busy && formError != null) formError.setVisibility(View.GONE);
    }

    private void scanEnrollment() {
        GmsBarcodeScannerOptions options = new GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build();
        GmsBarcodeScanner scanner = GmsBarcodeScanning.getClient(this, options);
        scanner.startScan()
                .addOnSuccessListener(barcode -> applyEnrollmentUri(barcode.getRawValue()))
                .addOnFailureListener(this::showFormError);
    }

    private void applyEnrollmentUri(String raw) {
        if (isFinishing() || isDestroyed() || !useEnrollmentCode || connectBusy) return;
        try {
            Uri uri = Uri.parse(raw == null ? "" : raw);
            if (!"capsulesms".equalsIgnoreCase(uri.getScheme())
                    || !"enroll".equalsIgnoreCase(uri.getHost())) {
                throw new IllegalArgumentException(getString(R.string.cloud_qr_invalid));
            }
            String server = uri.getQueryParameter("server");
            String code = uri.getQueryParameter("code");
            if (server == null || code == null) {
                throw new IllegalArgumentException(getString(R.string.cloud_qr_missing_fields));
            }
            serverInput.setText(CloudSyncApi.normalizeServerForRuntime(this, server));
            enrollmentInput.setText(code);
            Toast.makeText(this, R.string.cloud_qr_applied_toast, Toast.LENGTH_SHORT).show();
        } catch (Exception error) {
            showFormError(error);
        }
    }

    private void refreshDevices(boolean toastOnSuccess) {
        if (!new CloudSyncConfig(this).isConnected()) {
            renderConnectForm();
            return;
        }
        if (requestInFlight || savingRoutes) return;
        requestInFlight = true;
        boolean initialLoad = lastState == null;
        if (initialLoad) {
            renderConnectedLoading();
        } else {
            disableFooter(
                    getString(R.string.cloud_action_sync_now),
                    getString(R.string.cloud_action_refreshing));
            setRouteSwitchesEnabled(false);
        }
        beginOperation();
        io.execute(() -> {
            try {
                CloudSyncEngine.DeviceState state = CloudSyncEngine.getDeviceState(this);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    requestInFlight = false;
                    endOperation();
                    if (!new CloudSyncConfig(this).isConnected()) return;
                    lastError = null;
                    renderDevices(state);
                    if (toastOnSuccess) {
                        Toast.makeText(this, R.string.cloud_refreshed_toast, Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    requestInFlight = false;
                    endOperation();
                    if (!new CloudSyncConfig(this).isConnected()) return;
                    lastError = error;
                    if (lastState == null) {
                        renderLoadError(error);
                    } else {
                        enableFooter();
                        setRouteSwitchesEnabled(true);
                        applyStatus();
                        scrollToTop();
                        Toast.makeText(this, R.string.cloud_refresh_failed_toast, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void renderConnectedLoading() {
        content.removeAllViews();
        statusDot = null;
        statusText = null;
        statusHint = null;
        syncButton = null;
        refreshButton = null;
        disconnectButton = null;
        routeSwitches.clear();
        routeErrors.clear();
        addSectionTitle(getString(R.string.cloud_section_status));
        LinearLayout card = card();
        TextView loading = text(getString(R.string.cloud_loading_devices), 15, palette.textPrimary);
        loading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        card.addView(loading);
        TextView hint = text(getString(R.string.cloud_loading_devices_hint), 12, palette.textMuted);
        hint.setPadding(0, dp(6), 0, 0);
        card.addView(hint);
        content.addView(card, fieldParams());
    }

    private void renderLoadError(Exception error) {
        content.removeAllViews();
        statusDot = null;
        statusText = null;
        statusHint = null;
        syncButton = null;
        refreshButton = null;
        routeSwitches.clear();
        routeErrors.clear();
        addSectionTitle(getString(R.string.cloud_section_status));
        LinearLayout card = card();
        LinearLayout heading = row();
        heading.addView(dot(palette.danger), new LinearLayout.LayoutParams(
                dp(10), dp(10)));
        TextView title = text(getString(R.string.cloud_load_error_title), 16, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(8), 0, 0, 0);
        heading.addView(title);
        card.addView(heading);

        TextView message = text(
                getString(R.string.cloud_load_error_hint, errorMessage(error)), 13,
                palette.textSecondary);
        message.setLineSpacing(0, 1.3f);
        message.setPadding(0, dp(10), 0, 0);
        card.addView(message);

        CloudSyncConfig config = new CloudSyncConfig(this);
        card.addView(detailRow(getString(R.string.cloud_detail_account), valueOrDash(config.account())), topParams(10));
        card.addView(detailRow(getString(R.string.cloud_detail_server), hostOf(config.server())));

        Button retry = primaryButton(getString(R.string.action_retry));
        retry.setOnClickListener(v -> refreshDevices(false));
        card.addView(retry, heightParams(46, 16));
        content.addView(card, fieldParams());

        addDisconnectButton();
        animateContentIn();
    }

    private void renderDevices(CloudSyncEngine.DeviceState state) {
        lastState = state;
        lastError = null;
        pushTo.clear();
        pushTo.addAll(state.pushTo);
        receiveFrom.clear();
        receiveFrom.addAll(state.receiveFrom);
        allowRemoteSendFrom.clear();
        allowRemoteSendFrom.addAll(state.allowRemoteSendFrom);
        content.removeAllViews();
        statusDot = null;
        statusText = null;
        statusHint = null;
        syncButton = null;
        refreshButton = null;
        routeSwitches.clear();
        routeErrors.clear();

        addSectionTitle(getString(R.string.cloud_section_status));
        content.addView(statusCard(state), fieldParams());

        addSectionTitle(getString(R.string.cloud_section_devices));
        TextView hint = text(getString(R.string.cloud_devices_hint), 12, palette.textMuted);
        hint.setPadding(dp(4), 0, dp(4), dp(6));
        content.addView(hint);

        int otherCount = 0;
        for (CloudSyncEngine.Device device : state.devices) {
            if (device.id.equals(state.currentDeviceId)) continue;
            otherCount++;
            content.addView(deviceCard(device), fieldParams());
        }
        if (otherCount == 0) {
            LinearLayout emptyCard = card();
            TextView empty = text(
                    getString(R.string.cloud_devices_empty),
                    14, palette.textMuted);
            empty.setLineSpacing(0, 1.35f);
            emptyCard.addView(empty);
            content.addView(emptyCard, fieldParams());
        }

        LinearLayout actions = row();
        syncButton = secondaryButton(getString(R.string.cloud_action_sync_now));
        syncButton.setOnClickListener(v -> syncNow());
        refreshButton = secondaryButton(getString(R.string.cloud_action_refresh));
        refreshButton.setOnClickListener(v -> refreshDevices(true));
        actions.addView(syncButton, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
        LinearLayout.LayoutParams refreshParams = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.MATCH_PARENT, 1);
        refreshParams.setMargins(dp(10), 0, 0, 0);
        actions.addView(refreshButton, refreshParams);
        content.addView(actions, heightParams(46, 18));

        addDisconnectButton();

        applyStatus();
        animateContentIn();
    }

    private LinearLayout statusCard(CloudSyncEngine.DeviceState state) {
        LinearLayout card = card();
        LinearLayout statusRow = row();
        statusDot = new View(this);
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(10), dp(10)));
        statusText = text("", 16, palette.textPrimary);
        statusText.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        statusText.setPadding(dp(8), 0, 0, 0);
        statusText.setMaxLines(3);
        statusText.setEllipsize(TextUtils.TruncateAt.END);
        statusRow.addView(statusText);
        card.addView(statusRow);

        statusHint = text("", 12, palette.textMuted);
        statusHint.setLineSpacing(0, 1.2f);
        statusHint.setPadding(dp(18), dp(4), 0, 0);
        card.addView(statusHint);

        card.addView(divider(), heightParams(1, 10));
        card.addView(detailRow(getString(R.string.cloud_detail_account), valueOrDash(state.account)), topParams(8));
        card.addView(detailRow(getString(R.string.cloud_detail_server), hostOf(new CloudSyncConfig(this).server())));
        card.addView(detailRow(getString(R.string.cloud_detail_this_device), currentDeviceName(state)));
        String ownPublicKey = currentDevicePublicKey(state);
        if (ownPublicKey != null && !ownPublicKey.isBlank()) {
            card.addView(detailRow(getString(R.string.cloud_detail_own_fingerprint), CloudSyncConfig.keyFingerprint(ownPublicKey)));
        }
        return card;
    }

    private void applyStatus() {
        if (statusDot == null || statusText == null || statusHint == null) return;
        int color;
        String label;
        String hint;
        String syncError = new CloudSyncConfig(this).lastError();
        boolean hasError = lastError != null || !syncError.isBlank();
        if (hasError) {
            color = palette.danger;
            label = lastError != null ? errorMessage(lastError) : syncError;
            hint = lastError != null ? getString(R.string.cloud_status_retry_hint) : "";
        } else if (pushTo.isEmpty() && receiveFrom.isEmpty()) {
            color = warningColor();
            label = getString(R.string.cloud_status_no_routes);
            hint = getString(R.string.cloud_status_no_routes_hint);
        } else {
            color = successColor();
            label = getString(R.string.cloud_status_routes_active);
            hint = getString(R.string.cloud_status_routes_active_hint);
        }
        statusDot.setBackground(dotDrawable(color));
        statusText.setText(label);
        statusText.setTextColor(hasError ? palette.danger : palette.textPrimary);
        statusHint.setText(hint);
    }

    private LinearLayout deviceCard(CloudSyncEngine.Device device) {
        boolean fluid = device.isReceiveOnly();
        LinearLayout card = card();

        TextView name = text(device.name, 16, palette.textPrimary);
        name.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        name.setMaxLines(2);
        name.setEllipsize(TextUtils.TruncateAt.END);
        card.addView(name);

        LinearLayout meta = row();
        meta.setPadding(0, dp(8), 0, dp(10));
        TextView platform = text(
                fluid ? getString(R.string.cloud_platform_fluidcapsule) : platformLabel(device.platform),
                11, fluid ? palette.violetText : palette.accentText);
        platform.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        platform.setBackground(rounded(
                fluid ? palette.violetSurface : palette.accentSurface, 8));
        platform.setPadding(dp(8), dp(3), dp(8), dp(3));
        meta.addView(platform);
        TextView seen = text(
                getString(R.string.cloud_last_seen, relativeTime(device.lastSeenAt)),
                12, palette.textMuted);
        seen.setGravity(Gravity.END);
        meta.addView(seen, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        card.addView(meta);

        card.addView(detailRow(getString(R.string.cloud_detail_fingerprint),
                CloudSyncConfig.keyFingerprint(device.publicKey)));
        CloudSyncConfig config = new CloudSyncConfig(this);
        String pinnedKey = config.pinnedPeerKey(device.id);
        boolean keyMismatch = pinnedKey != null
                && device.publicKey != null && !device.publicKey.isBlank()
                && !pinnedKey.equals(device.publicKey.trim());
        if (keyMismatch) {
            LinearLayout warningBox = new LinearLayout(this);
            warningBox.setOrientation(LinearLayout.VERTICAL);
            warningBox.setPadding(dp(12), dp(10), dp(12), dp(10));
            warningBox.setBackground(rounded(palette.dangerSurface, 12));
            TextView warnText = text(
                    getString(R.string.cloud_key_changed_warning,
                            CloudSyncConfig.keyFingerprint(pinnedKey),
                            CloudSyncConfig.keyFingerprint(device.publicKey)),
                    12, palette.danger);
            warnText.setLineSpacing(0, 1.25f);
            warningBox.addView(warnText);
            Button trustBtn = destructiveButton(getString(R.string.cloud_action_trust_new_key));
            trustBtn.setTextSize(13);
            trustBtn.setOnClickListener(v -> confirmTrustNewKey(device, pinnedKey));
            warningBox.addView(trustBtn, heightParams(40, 8));
            LinearLayout.LayoutParams warnParams = topParams(6);
            warnParams.setMargins(0, dp(6), 0, dp(10));
            card.addView(warningBox, warnParams);
        }

        card.addView(divider(), heightParams(1, 0));
        TextView inlineError = text("", 12, palette.danger);
        inlineError.setLineSpacing(0, 1.2f);
        inlineError.setPadding(0, dp(8), 0, 0);
        inlineError.setVisibility(View.GONE);
        routeErrors.add(inlineError);

        if (fluid) {
            addSwitchRow(card, device.id, true,
                    getString(R.string.cloud_switch_push_fluid),
                    pushTo.contains(device.id), inlineError);
        } else {
            addSwitchRow(card, device.id, true,
                    getString(R.string.cloud_switch_push_peer),
                    pushTo.contains(device.id), inlineError);
            addSwitchRow(card, device.id, false,
                    getString(R.string.cloud_switch_receive_peer),
                    receiveFrom.contains(device.id), inlineError);
            addRemoteSendSwitchRow(card, device, inlineError);
        }
        card.addView(inlineError);
        return card;
    }

    private void addRemoteSendSwitchRow(
            LinearLayout card, CloudSyncEngine.Device device, TextView inlineError) {
        boolean allowed = allowRemoteSendFrom.contains(device.id);
        boolean pushEnabled = pushTo.contains(device.id);
        LinearLayout row = row();
        row.setMinimumHeight(dp(48));
        row.setPadding(0, dp(6), 0, dp(2));

        LinearLayout labelBox = new LinearLayout(this);
        labelBox.setOrientation(LinearLayout.VERTICAL);
        TextView title = text(getString(R.string.cloud_remote_send_title), 14, palette.textPrimary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        TextView warning = text(
                getString(pushEnabled || allowed
                        ? R.string.cloud_remote_send_warning_active
                        : R.string.cloud_remote_send_warning_locked),
                12, allowed ? palette.danger : palette.textMuted);
        warning.setLineSpacing(0, 1.2f);
        warning.setPadding(0, dp(3), 0, 0);
        labelBox.addView(title);
        labelBox.addView(warning);
        row.addView(labelBox, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Switch toggle = new Switch(this);
        toggle.setShowText(false);
        toggle.setChecked(allowed);
        toggle.setEnabled(pushEnabled || allowed);
        toggle.setContentDescription(getString(R.string.cloud_remote_send_cd, device.name));
        toggle.setOnCheckedChangeListener((button, value) -> {
            if (bindingSwitch) return;
            Motion.performTick(button);
            if (value) {
                new AlertDialog.Builder(this)
                        .setTitle(getString(R.string.cloud_remote_send_dialog_title, device.name))
                        .setMessage(R.string.cloud_remote_send_dialog_message)
                        .setNegativeButton(R.string.action_cancel, (dialog, which) -> setSwitchSilently(button, false))
                        .setOnCancelListener(dialog -> setSwitchSilently(button, false))
                        .setPositiveButton(R.string.cloud_action_confirm_enable, (dialog, which) -> {
                            Motion.pulse(button, Motion.Tier.SNAPPY);
                            toggleRemoteSend(device.id, true, button, inlineError);
                        })
                        .show();
            } else {
                Motion.pulse(button, Motion.Tier.SNAPPY);
                toggleRemoteSend(device.id, false, button, inlineError);
            }
        });
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.setMargins(dp(12), 0, 0, 0);
        row.addView(toggle, toggleParams);
        card.addView(row);
        routeSwitches.add(toggle);
    }

    private void toggleRemoteSend(
            String deviceId, boolean enabled, CompoundButton button, TextView inlineError) {
        if (savingRoutes || requestInFlight || connectBusy) {
            setSwitchSilently(button, !enabled);
            return;
        }
        boolean previous = allowRemoteSendFrom.contains(deviceId);
        savingRoutes = true;
        for (TextView error : routeErrors) error.setVisibility(View.GONE);
        setRouteSwitchesEnabled(false);
        disableFooter(getString(R.string.cloud_action_sync_now), getString(R.string.cloud_action_refresh));
        beginOperation();
        io.execute(() -> {
            try {
                CloudSyncEngine.DeviceState state = CloudSyncEngine.updateRemoteSendPermission(
                        this, deviceId, enabled);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    savingRoutes = false;
                    endOperation();
                    if (!new CloudSyncConfig(this).isConnected()) return;
                    renderDevices(state);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    savingRoutes = false;
                    endOperation();
                    setSwitchSilently(button, previous);
                    setRouteSwitchesEnabled(true);
                    enableFooter();
                    inlineError.setText(errorMessage(error));
                    inlineError.setVisibility(View.VISIBLE);
                    Motion.popIn(inlineError, 0.96f, dp(6));
                    lastError = error;
                    applyStatus();
                });
            }
        });
    }

    private void confirmTrustNewKey(CloudSyncEngine.Device device, String pinnedKey) {
        new AlertDialog.Builder(this)
                .setTitle(getString(R.string.cloud_trust_key_dialog_title, device.name))
                .setMessage(getString(R.string.cloud_trust_key_dialog_message,
                        CloudSyncConfig.keyFingerprint(pinnedKey),
                        CloudSyncConfig.keyFingerprint(device.publicKey)))
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.cloud_action_confirm_trust, (dialog, which) -> {
                    io.execute(() -> {
                        new CloudSyncConfig(this).trustPeerKey(device.id, device.publicKey);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            Toast.makeText(this, R.string.cloud_trusted_key_toast, Toast.LENGTH_SHORT).show();
                            refreshDevices(false);
                        });
                    });
                })
                .show();
    }

    private void addSwitchRow(
            LinearLayout card, String deviceId, boolean push, String label,
            boolean checked, TextView inlineError) {
        LinearLayout row = row();
        row.setMinimumHeight(dp(48));
        row.setPadding(0, dp(4), 0, dp(2));
        TextView title = text(label, 14, palette.textPrimary);
        title.setLineSpacing(0, 1.15f);
        row.addView(title, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));

        Switch toggle = new Switch(this);
        toggle.setShowText(false);
        toggle.setChecked(checked);
        toggle.setContentDescription(label);
        toggle.setOnCheckedChangeListener((button, value) -> {
            if (bindingSwitch) return;
            Motion.performTick(button);
            Motion.pulse(button, Motion.Tier.SNAPPY);
            toggleRoute(deviceId, push, value, button, inlineError);
        });
        LinearLayout.LayoutParams toggleParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        toggleParams.setMargins(dp(12), 0, 0, 0);
        row.addView(toggle, toggleParams);
        card.addView(row);
        routeSwitches.add(toggle);
    }

    private void toggleRoute(
            String deviceId, boolean push, boolean checked,
            CompoundButton button, TextView inlineError) {
        if (savingRoutes || requestInFlight || connectBusy) {
            setSwitchSilently(button, !checked);
            return;
        }
        boolean previous = push ? pushTo.contains(deviceId) : receiveFrom.contains(deviceId);
        savingRoutes = true;
        for (TextView error : routeErrors) error.setVisibility(View.GONE);
        setRouteSwitchesEnabled(false);
        disableFooter(
                getString(R.string.cloud_action_sync_now),
                getString(R.string.cloud_action_refresh));
        beginOperation();
        io.execute(() -> {
            try {
                CloudSyncEngine.DeviceState state = CloudSyncEngine.updateRoute(
                        this, deviceId, push, checked);
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    savingRoutes = false;
                    endOperation();
                    if (!new CloudSyncConfig(this).isConnected()) return;
                    renderDevices(state);
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed()) return;
                    savingRoutes = false;
                    endOperation();
                    setSwitchSilently(button, previous);
                    setRouteSwitchesEnabled(true);
                    enableFooter();
                    inlineError.setText(errorMessage(error));
                    inlineError.setVisibility(View.VISIBLE);
                    Motion.popIn(inlineError, 0.96f, dp(6));
                    lastError = error;
                    applyStatus();
                });
            }
        });
    }

    private void setRouteSwitchesEnabled(boolean enabled) {
        for (Switch toggle : routeSwitches) toggle.setEnabled(enabled);
    }

    private void setSwitchSilently(CompoundButton button, boolean checked) {
        bindingSwitch = true;
        try {
            button.setChecked(checked);
        } finally {
            bindingSwitch = false;
        }
    }

    private void syncNow() {
        if (requestInFlight || savingRoutes || lastState == null) return;
        requestInFlight = true;
        disableFooter(
                getString(R.string.cloud_action_syncing),
                getString(R.string.cloud_action_refresh));
        setRouteSwitchesEnabled(false);
        beginOperation();
        CloudSyncEngine.syncAsync(this, (count, error) -> runOnUiThread(() -> {
            if (isFinishing() || isDestroyed()) return;
            requestInFlight = false;
            endOperation();
            if (!new CloudSyncConfig(this).isConnected()) return;
            enableFooter();
            setRouteSwitchesEnabled(true);
            if (error != null) {
                lastError = error;
                applyStatus();
                scrollToTop();
                Toast.makeText(this, R.string.cloud_sync_failed_toast, Toast.LENGTH_SHORT).show();
            } else {
                lastError = null;
                applyStatus();
                String msg = count == 0
                        ? getString(R.string.cloud_sync_no_new_toast)
                        : getResources().getQuantityString(
                                R.plurals.cloud_synced_messages_count, count, count);
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
            }
        }));
    }

    private void addDisconnectButton() {
        disconnectButton = destructiveButton(getString(R.string.cloud_action_disconnect));
        disconnectButton.setOnClickListener(v -> confirmDisconnect());
        content.addView(disconnectButton, heightParams(48, 10));
    }

    private void confirmDisconnect() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.cloud_disconnect_dialog_title)
                .setMessage(R.string.cloud_disconnect_dialog_message)
                .setNegativeButton(R.string.action_cancel, null)
                .setPositiveButton(R.string.cloud_action_disconnect_confirm, (dialog, which) -> {
                    if (requestInFlight || savingRoutes) return;
                    requestInFlight = true;
                    disableFooter(
                            getString(R.string.cloud_action_sync_now),
                            getString(R.string.cloud_action_refresh));
                    if (disconnectButton != null) {
                        disconnectButton.setText(R.string.cloud_action_disconnecting);
                    }
                    beginOperation();
                    io.execute(() -> {
                        boolean revoked = CloudSyncEngine.disconnect(this);
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            requestInFlight = false;
                            endOperation();
                            useEnrollmentCode = true;
                            lastState = null;
                            lastError = null;
                            pushTo.clear();
                            receiveFrom.clear();
                            allowRemoteSendFrom.clear();
                            renderConnectForm();
                            if (!revoked) {
                                Toast.makeText(this, R.string.cloud_disconnect_offline_toast,
                                        Toast.LENGTH_LONG).show();
                            }
                        });
                    });
                })
                .show();
    }

    private void disableFooter(String syncLabel, String refreshLabel) {
        if (disconnectButton != null) disconnectButton.setEnabled(false);
        if (syncButton != null) {
            syncButton.setEnabled(false);
            syncButton.setText(syncLabel);
            Motion.springAlpha(syncButton, 0.6f, Motion.Tier.SNAPPY, null);
        }
        if (refreshButton != null) {
            refreshButton.setEnabled(false);
            refreshButton.setText(refreshLabel);
            Motion.springAlpha(refreshButton, 0.6f, Motion.Tier.SNAPPY, null);
        }
    }

    private void enableFooter() {
        if (disconnectButton != null) disconnectButton.setEnabled(true);
        if (syncButton != null) {
            syncButton.setEnabled(true);
            syncButton.setText(R.string.cloud_action_sync_now);
            Motion.springAlpha(syncButton, 1f, Motion.Tier.SNAPPY, null);
        }
        if (refreshButton != null) {
            refreshButton.setEnabled(true);
            refreshButton.setText(R.string.cloud_action_refresh);
            Motion.springAlpha(refreshButton, 1f, Motion.Tier.SNAPPY, null);
        }
    }

    private void resetTransientState() {
        connectBusy = false;
        requestInFlight = false;
        savingRoutes = false;
        activeOperations = 0;
        if (progress != null) {
            Motion.cancelAll(progress);
            progress.setVisibility(View.GONE);
            progress.setAlpha(1f);
        }
    }

    private void beginOperation() {
        activeOperations++;
        if (progress.getVisibility() != View.VISIBLE) {
            progress.setVisibility(View.VISIBLE);
            if (Motion.isEnabled(this)) {
                progress.setAlpha(0f);
                Motion.springAlpha(progress, 1f, Motion.Tier.SNAPPY, null);
            } else {
                progress.setAlpha(1f);
            }
        }
    }

    private void endOperation() {
        if (activeOperations > 0) activeOperations--;
        if (activeOperations == 0) {
            if (Motion.isEnabled(this)) {
                Motion.springAlpha(progress, 0f, Motion.Tier.SNAPPY, () -> {
                    if (activeOperations == 0) {
                        progress.setVisibility(View.GONE);
                        progress.setAlpha(1f);
                    }
                });
            } else {
                progress.setVisibility(View.GONE);
                progress.setAlpha(1f);
            }
        }
    }

    private void animateContentIn() {
        if (content == null) return;
        Motion.cancelAll(content);
        if (Motion.isEnabled(this)) {
            content.setAlpha(0.86f);
            content.setTranslationY(dp(6));
            Motion.springAlpha(content, 1f, Motion.Tier.SMOOTH, null);
            Motion.springTranslationY(content, 0f, Motion.Tier.SMOOTH, 0f, null);
        } else {
            content.setAlpha(1f);
            content.setTranslationY(0f);
        }
    }

    private void scrollToTop() {
        if (scrollView != null) scrollView.smoothScrollTo(0, 0);
    }

    private String currentDeviceName(CloudSyncEngine.DeviceState state) {
        for (CloudSyncEngine.Device device : state.devices) {
            if (device.id.equals(state.currentDeviceId)) return device.name;
        }
        return Build.MANUFACTURER + " " + Build.MODEL;
    }

    private String currentDevicePublicKey(CloudSyncEngine.DeviceState state) {
        for (CloudSyncEngine.Device device : state.devices) {
            if (device.id.equals(state.currentDeviceId)) return device.publicKey;
        }
        return null;
    }

    private String platformLabel(String platform) {
        if (platform == null || platform.isBlank()) {
            return getString(R.string.cloud_platform_unknown);
        }
        if (platform.startsWith("android-")) {
            String version = platform.substring("android-".length()).trim();
            return version.isEmpty() ? "Android" : "Android " + version;
        }
        return platform;
    }

    private String relativeTime(long lastSeenAt) {
        if (lastSeenAt <= 0) return getString(R.string.cloud_last_seen_never);
        long elapsed = System.currentTimeMillis() - lastSeenAt;
        if (elapsed < 0) elapsed = 0;
        if (elapsed < 60_000L) return getString(R.string.cloud_last_seen_just_now);
        if (elapsed < 3_600_000L) {
            int mins = (int) (elapsed / 60_000L);
            return getResources().getQuantityString(R.plurals.relative_minutes_ago, mins, mins);
        }
        if (elapsed < 86_400_000L) {
            int hours = (int) (elapsed / 3_600_000L);
            return getResources().getQuantityString(R.plurals.relative_hours_ago, hours, hours);
        }
        return DateFormat.getDateInstance(DateFormat.MEDIUM).format(new Date(lastSeenAt));
    }

    private String hostOf(String server) {
        if (server == null || server.isBlank()) return "—";
        try {
            Uri uri = Uri.parse(server);
            String authority = uri.getAuthority();
            if (authority != null && !authority.isBlank()) return authority;
            String host = uri.getHost();
            if (host != null && !host.isBlank()) return host;
        } catch (Exception ignored) {}
        return server;
    }

    private String valueOrDash(String value) {
        return value == null || value.isBlank() ? "—" : value;
    }

    private String errorMessage(Exception error) {
        if (error == null) return getString(R.string.cloud_unknown_error);
        String message = error.getMessage();
        if (message == null || message.isBlank()) return error.getClass().getSimpleName();
        return message;
    }

    private void showFormError(Exception error) {
        showFormError(errorMessage(error));
    }

    private void showFormError(String message) {
        if (formError == null) return;
        boolean wasHidden = formError.getVisibility() != View.VISIBLE;
        formError.setText(message);
        formError.setVisibility(View.VISIBLE);
        if (wasHidden) {
            Motion.popIn(formError, 0.96f, dp(6));
        } else {
            Motion.pulse(formError, Motion.Tier.SNAPPY);
        }
    }

    private LinearLayout detailRow(String label, String value) {
        LinearLayout row = row();
        row.setPadding(0, dp(4), 0, dp(2));
        TextView key = text(label, 13, palette.textMuted);
        key.setMinWidth(dp(56));
        TextView detail = text(value, 13, palette.textPrimary);
        detail.setSingleLine(true);
        detail.setEllipsize(TextUtils.TruncateAt.END);
        row.addView(key);
        row.addView(detail, new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        return row;
    }

    private View divider() {
        View divider = new View(this);
        divider.setBackgroundColor(palette.surfaceMuted);
        return divider;
    }

    private View dot(int color) {
        View dot = new View(this);
        dot.setBackground(dotDrawable(color));
        return dot;
    }

    private GradientDrawable dotDrawable(int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    private int successColor() {
        return palette.dark ? 0xFF63D68C : 0xFF148A4B;
    }

    private int warningColor() {
        return palette.dark ? 0xFFE6B75B : 0xFFB26A00;
    }

    private void addSectionTitle(String value) {
        TextView title = text(value, 14, palette.textSecondary);
        title.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        title.setPadding(dp(4), dp(14), dp(4), dp(8));
        content.addView(title);
    }

    private TextView fieldLabel(String value) {
        TextView label = text(value, 13, palette.textSecondary);
        label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        label.setPadding(dp(2), 0, dp(2), dp(6));
        return label;
    }

    private EditText input(String hint, boolean password) {
        EditText field = new EditText(this);
        field.setHint(hint);
        field.setTextSize(15);
        field.setTextColor(palette.textPrimary);
        field.setHintTextColor(palette.textMuted);
        field.setSingleLine(true);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setPadding(dp(14), 0, dp(14), 0);
        final GradientDrawable fieldBg = FluidRibbonDrawables.borderedCard(
                palette.surfaceMuted, palette.border, dp(14), dp(1));
        field.setBackground(fieldBg);
        field.setOnFocusChangeListener((v, hasFocus) -> {
            int from = hasFocus ? palette.border : palette.borderFocus;
            int to = hasFocus ? palette.borderFocus : palette.border;
            int strokePx = dp(hasFocus ? 2 : 1);
            Motion.animateColor(field, "focus_border", from, to,
                    c -> fieldBg.setStroke(strokePx, c));
        });
        field.setMinHeight(dp(48));
        if (password) field.setInputType(
                InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return field;
    }

    private TextView errorBanner() {
        TextView banner = text("", 13, palette.danger);
        banner.setLineSpacing(0, 1.2f);
        banner.setPadding(dp(14), dp(12), dp(14), dp(12));
        banner.setBackground(rounded(palette.dangerSurface, 14));
        banner.setVisibility(View.GONE);
        return banner;
    }

    private LinearLayout card() {
        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.VERTICAL);
        value.setPadding(dp(16), dp(16), dp(16), dp(16));
        value.setBackground(FluidRibbonDrawables.borderedCard(
                palette.surface, palette.border, dp(20), dp(1)));
        return value;
    }

    private LinearLayout row() {
        LinearLayout value = new LinearLayout(this);
        value.setOrientation(LinearLayout.HORIZONTAL);
        value.setGravity(Gravity.CENTER_VERTICAL);
        return value;
    }

    private Button primaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(Color.WHITE);
        button.setAllCaps(false);
        button.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.gradientPill(palette.accent, palette.accentEnd, dp(16)),
                dp(16), palette.rippleOnAccent));
        Motion.attachPressScale(button);
        return button;
    }

    private Button secondaryButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(palette.textPrimary);
        button.setAllCaps(false);
        button.setBackground(FluidRibbonDrawables.rippleWrap(
                FluidRibbonDrawables.borderedCard(palette.surfaceMuted, palette.border, dp(16), dp(1)),
                dp(16), palette.ripple));
        Motion.attachPressScale(button);
        return button;
    }

    private Button destructiveButton(String label) {
        Button button = new Button(this);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(palette.danger);
        button.setAllCaps(false);
        button.setBackground(FluidRibbonDrawables.rippleWrap(
                rounded(palette.dangerSurface, 16), dp(16), palette.ripple));
        Motion.attachPressScale(button);
        return button;
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        return view;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(dp(radiusDp));
        return drawable;
    }

    private LinearLayout.LayoutParams fieldParams() {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, 0, 0, dp(10));
        return params;
    }

    private LinearLayout.LayoutParams inputParams() {
        return new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(48));
    }

    private LinearLayout.LayoutParams topParams(int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.setMargins(0, dp(topDp), 0, 0);
        return params;
    }

    private LinearLayout.LayoutParams heightParams(int heightDp, int topDp) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(heightDp));
        params.setMargins(0, dp(topDp), 0, 0);
        return params;
    }

    private String currentText(EditText field) {
        return field == null ? "" : field.getText().toString();
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    @Override protected void onDestroy() {
        io.shutdownNow();
        super.onDestroy();
    }

}
