/*
 * Copyright (C) 2020 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.quickstep.views;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Paint;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.Log;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.View.OnClickListener;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.IntDef;
import androidx.annotation.Nullable;

import com.android.launcher3.DeviceProfile;
import com.android.launcher3.Insettable;
import com.android.launcher3.LauncherPrefs;
import com.android.launcher3.R;
import com.android.launcher3.anim.AnimatedFloat;
import com.android.launcher3.display.DisplayController;
import com.android.launcher3.util.MultiValueAlpha;
import com.android.launcher3.util.NavigationMode;
import com.android.quickstep.TaskOverlayFactory.OverlayUICallbacks;
import com.android.quickstep.util.LayoutUtils;
import com.android.wm.shell.shared.TypefaceUtils;
import com.android.wm.shell.shared.TypefaceUtils.FontFamily;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.Arrays;

/**
 * View for showing action buttons in Overview
 */
public class OverviewActionsView<T extends OverlayUICallbacks> extends FrameLayout
        implements OnClickListener, Insettable,
        SharedPreferences.OnSharedPreferenceChangeListener {
    public static final String TAG = "OverviewActionsView";
    private final Rect mInsets = new Rect();

    /**
     * We need to over-ride here due to liveTile mode, the [OverviewInputConsumer] is added, which
     * consumes all [InputEvent]'s and focus isn't moved correctly.
     */
    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() != KeyEvent.ACTION_DOWN) return super.dispatchKeyEvent(event);

        View currentFocus = findFocus();
        if (currentFocus == null) return super.dispatchKeyEvent(event);

        View nextFocus = null;
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_DPAD_LEFT -> nextFocus = focusSearch(currentFocus,
                    FOCUS_BACKWARD);
            case KeyEvent.KEYCODE_DPAD_RIGHT -> nextFocus = focusSearch(currentFocus,
                    FOCUS_FORWARD);
            case KeyEvent.KEYCODE_TAB -> nextFocus = focusSearch(currentFocus,
                    event.isShiftPressed() ? FOCUS_BACKWARD : FOCUS_FORWARD);
        }

        if (nextFocus != null) {
            return nextFocus.requestFocus();
        }

        return super.dispatchKeyEvent(event);
    }

    @IntDef(flag = true, value = {
            HIDDEN_NON_ZERO_ROTATION,
            HIDDEN_NO_TASKS,
            HIDDEN_NO_RECENTS,
            HIDDEN_SPLIT_SCREEN,
            HIDDEN_SPLIT_SELECT_ACTIVE,
            HIDDEN_ACTIONS_IN_MENU,
            HIDDEN_DESKTOP
    })
    @Retention(RetentionPolicy.SOURCE)
    public @interface ActionsHiddenFlags { }

    public static final int HIDDEN_NON_ZERO_ROTATION = 1 << 0;
    public static final int HIDDEN_NO_TASKS = 1 << 1;
    public static final int HIDDEN_NO_RECENTS = 1 << 2;
    public static final int HIDDEN_SPLIT_SCREEN = 1 << 3;
    public static final int HIDDEN_SPLIT_SELECT_ACTIVE = 1 << 4;
    public static final int HIDDEN_ACTIONS_IN_MENU = 1 << 5;
    public static final int HIDDEN_DESKTOP = 1 << 6;

    @IntDef(flag = true, value = {
            DISABLED_SCROLLING,
            DISABLED_ROTATED,
            DISABLED_NO_THUMBNAIL})
    @Retention(RetentionPolicy.SOURCE)
    public @interface ActionsDisabledFlags { }

    public static final int DISABLED_SCROLLING = 1 << 0;
    public static final int DISABLED_ROTATED = 1 << 1;
    public static final int DISABLED_NO_THUMBNAIL = 1 << 2;

    private static final int INDEX_CONTENT_ALPHA = 0;
    private static final int INDEX_VISIBILITY_ALPHA = 1;
    private static final int INDEX_FULLSCREEN_ALPHA = 2;
    private static final int INDEX_HIDDEN_FLAGS_ALPHA = 3;
    // The alpha on the actions view as a result of the share targets being present
    private static final int INDEX_SHARE_TARGET_ALPHA = 4;
    private static final int INDEX_SCROLL_ALPHA = 5;
    private static final int INDEX_GROUPED_ALPHA = 6;
    private static final int INDEX_3P_LAUNCHER = 7;
    private static final int NUM_ALPHAS = 8;

    public @interface SplitButtonHiddenFlags { }
    public static final int FLAG_SMALL_SCREEN_HIDE_SPLIT = 1 << 0;

    /**
     * Holds an AnimatedFloat for each alpha property, used to set or animate alpha values in
     * {@link #mMultiValueAlphas}.
     */
    private final AnimatedFloat[] mAlphaProperties = new AnimatedFloat[NUM_ALPHAS];

    /** Holds MultiValueAlpha values for all actions bars */
    private final MultiValueAlpha[] mMultiValueAlphas = new MultiValueAlpha[2];
    /** Index used for single-task actions in the mMultiValueAlphas array */
    private static final int ACTIONS_ALPHAS = 0;
    /** Index used for grouped-task actions in the mMultiValueAlphas array */
    private static final int GROUP_ACTIONS_ALPHAS = 1;

    /** Container for the action buttons below a focused, non-split Overview tile. */
    protected LinearLayout mActionButtons;
    private Button mSplitButton;
    /**
     * The "save app pair" button. Currently this is the only button that is not contained in
     * mActionButtons, since it is the sole button that appears for a grouped task.
     */
    private Button mSaveAppPairButton;

    @ActionsHiddenFlags
    private int mHiddenFlags;

    @ActionsDisabledFlags
    protected int mDisabledFlags;

    @SplitButtonHiddenFlags
    private int mSplitButtonHiddenFlags;

    @Nullable
    protected T mCallbacks;

    @Nullable
    protected DeviceProfile mDp;
    private final Rect mTaskSize = new Rect();
    private boolean mIsGroupedTask = false;
    private boolean mCanSaveAppPair = false;

    private String mRecentsActions = "both";
    // Only the launcher recents host the "Clear all" button in this row (LauncherRecentsView);
    // the fallback recents and the Go launcher keep it in the carousel / elsewhere.
    private boolean mRowClearAllSupported = false;
    private final SharedPreferences mPrefs;
    private boolean mPrefsRegistered;
    @Nullable
    private MemInfoView mMemInfoView;

    public OverviewActionsView(Context context) {
        this(context, null);
    }

    public OverviewActionsView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public OverviewActionsView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr, 0);
        mPrefs = LauncherPrefs.getPrefs(context);
        mRecentsActions = LauncherPrefs.RECENTS_ACTIONS.get(context);
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        // Initialize 2 view containers: one for single tasks, one for grouped tasks.
        // These will take up the same space on the screen and alternate visibility as needed.
        // Currently, the only grouped task action is "save app pairs".
        mActionButtons = findViewById(R.id.action_buttons);
        mSaveAppPairButton = findViewById(R.id.action_save_app_pair);
        TypefaceUtils.setTypeface(mSaveAppPairButton, FontFamily.GSF_LABEL_LARGE);
        // Initialize a list to hold alphas for mActionButtons and any group action buttons.
        mMultiValueAlphas[ACTIONS_ALPHAS] = new MultiValueAlpha(mActionButtons, NUM_ALPHAS);
        mMultiValueAlphas[GROUP_ACTIONS_ALPHAS] =
                new MultiValueAlpha(mSaveAppPairButton, NUM_ALPHAS);
        Arrays.stream(mMultiValueAlphas).forEach(a -> a.setUpdateVisibility(true));
        // To control alpha simultaneously on mActionButtons and any group action buttons, we set up
        // an AnimatedFloat for each alpha property.
        for (int i = 0; i < NUM_ALPHAS; i++) {
            final int index = i;
            mAlphaProperties[index] = new AnimatedFloat(() -> {
                for (MultiValueAlpha multiValueAlpha : mMultiValueAlphas) {
                    multiValueAlpha.get(index).setValue(mAlphaProperties[index].value);
                }
                updateMemInfoAlpha();
            }, 1f /* initialValue */);
        }

        // The screenshot button is implemented as a Button in launcher3 and NexusLauncher, but is
        // an ImageButton in go launcher (does not share a common class with Button). Take care when
        // casting this.
        View screenshotButton = findViewById(R.id.action_screenshot);
        screenshotButton.setOnClickListener(this);
        mSplitButton = findViewById(R.id.action_split);
        mSplitButton.setOnClickListener(this);
        mSaveAppPairButton.setOnClickListener(this);
        updateActionButtonVisibility();

        // Memory summary under the cards (overview_actions_container.xml). Optional: the go
        // layout and older layouts do not have it.
        mMemInfoView = findViewById(R.id.recents_meminfo);
        updateMemInfoVisibility();
        updateMemInfoAlpha();
        updateMemInfoPosition();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!mPrefsRegistered) {
            mPrefs.registerOnSharedPreferenceChangeListener(this);
            mPrefsRegistered = true;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        if (mPrefsRegistered) {
            mPrefs.unregisterOnSharedPreferenceChangeListener(this);
            mPrefsRegistered = false;
        }
        super.onDetachedFromWindow();
    }

    private boolean showScreenshotButton() {
        return "screenshot".equals(mRecentsActions) || "both".equals(mRecentsActions);
    }

    private boolean showClearAllButton() {
        return "clear_all".equals(mRecentsActions) || "both".equals(mRecentsActions);
    }

    /**
     * Tells the row whether the host recents view supports its "Clear all" button (only
     * LauncherRecentsView does; the fallback recents keep clear-all in the carousel).
     */
    public void setRowClearAllSupported(boolean supported) {
        if (mRowClearAllSupported == supported) {
            return;
        }
        mRowClearAllSupported = supported;
        updateActionButtonVisibility();
    }

    /**
     * Applies the "Buttons under cards" preference: the chosen buttons are shown in the row
     * below the cards, the others are removed from the layout. When only one button is left it
     * is centered under the cards: the row is a centered wrap_content LinearLayout, so the
     * Clear all button only has to drop its start margin (the gap to the hidden Screenshot
     * button) to sit exactly in the middle.
     */
    private void updateActionButtonVisibility() {
        boolean showScreenshot = showScreenshotButton();
        boolean showClearAll = showClearAllButton() && mRowClearAllSupported;
        View screenshotButton = findViewById(R.id.action_screenshot);
        if (screenshotButton != null) {
            int visibility = showScreenshot ? VISIBLE : GONE;
            if (screenshotButton.getVisibility() != visibility) {
                screenshotButton.setVisibility(visibility);
            }
        }
        View clearAllButton = findViewById(R.id.action_clear_all);
        if (clearAllButton != null) {
            int visibility = showClearAll ? VISIBLE : GONE;
            if (clearAllButton.getVisibility() != visibility) {
                clearAllButton.setVisibility(visibility);
            }
            ViewGroup.LayoutParams params = clearAllButton.getLayoutParams();
            if (params instanceof ViewGroup.MarginLayoutParams marginParams) {
                int spacing = showScreenshot
                        ? getResources().getDimensionPixelSize(
                                R.dimen.overview_actions_button_spacing)
                        : 0;
                if (marginParams.getMarginStart() != spacing) {
                    marginParams.setMarginStart(spacing);
                    clearAllButton.setLayoutParams(marginParams);
                }
            }
        }
        if (mActionButtons != null) {
            mActionButtons.requestLayout();
        }
    }

    /**
     * Shows or hides the memory summary according to the "Memory info" preference. The line
     * itself lives in overview_actions_container.xml below the action buttons; it is centered
     * and sits just above the navigation bar, so neither the cards nor the buttons have to move.
     */
    private void updateMemInfoVisibility() {
        if (mMemInfoView == null) {
            return;
        }
        boolean show = LauncherPrefs.RECENTS_MEMINFO.get(getContext());
        int visibility = show ? VISIBLE : GONE;
        if (mMemInfoView.getVisibility() != visibility) {
            mMemInfoView.setVisibility(visibility);
        }
        if (show) {
            mMemInfoView.refresh();
            updateMemInfoAlpha();
            updateMemInfoPosition();
        }
    }

    /**
     * The memory summary follows the same alphas as the action row (fullscreen progress, hidden
     * flags, scroll, etc.), so it fades together with the Screenshot / Clear all buttons.
     */
    private void updateMemInfoAlpha() {
        if (mMemInfoView == null) {
            return;
        }
        float alpha = 1f;
        for (int i = 0; i < NUM_ALPHAS; i++) {
            alpha *= mAlphaProperties[i].value;
        }
        mMemInfoView.setViewAlpha(alpha);
    }

    /**
     * Centers the memory summary horizontally and vertically in the free band between the
     * action row ("Screenshot / Clear all") and the navigation bar: the line sits right in the
     * middle of that band. If the band is too narrow, or on large screens, it falls back to
     * {@code recents_meminfo_bottom_margin} (6dp) above the navigation bar / taskbar so it never
     * rides over them.
     */
    private void updateMemInfoPosition() {
        if (mMemInfoView == null || mDp == null) {
            return;
        }
        ViewGroup.LayoutParams params = mMemInfoView.getLayoutParams();
        if (!(params instanceof FrameLayout.LayoutParams frameParams)) {
            return;
        }
        int bottomInset = mDp.getOverviewActionsClaimedSpaceBelow();
        int minGap = getResources().getDimensionPixelSize(R.dimen.recents_meminfo_bottom_margin);
        int bottomMargin = bottomInset + minGap;
        if (!mDp.getDeviceProperties().isLargeScreen()) {
            // getBottomMargin() is the action row's bottom margin, so its bottom edge is at
            // height - getBottomMargin(), and the navigation bar starts at height - bottomInset.
            Paint.FontMetricsInt fm = mMemInfoView.getPaint().getFontMetricsInt();
            int textHeight = fm.descent - fm.ascent;
            int freeBand = getBottomMargin() - bottomInset;
            if (freeBand > textHeight) {
                bottomMargin = bottomInset + (freeBand - textHeight) / 2;
            }
        }
        int gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        if (frameParams.bottomMargin != bottomMargin || frameParams.gravity != gravity) {
            frameParams.bottomMargin = bottomMargin;
            frameParams.gravity = gravity;
            mMemInfoView.setLayoutParams(frameParams);
        }
    }

    @Override
    public void onSharedPreferenceChanged(SharedPreferences prefs, String key) {
        if (LauncherPrefs.RECENTS_ACTIONS.getSharedPrefKey().equals(key)) {
            mRecentsActions = LauncherPrefs.RECENTS_ACTIONS.get(getContext());
            updateActionButtonVisibility();
        } else if (LauncherPrefs.RECENTS_MEMINFO.getSharedPrefKey().equals(key)) {
            updateMemInfoVisibility();
        } else if (LauncherPrefs.RECENTS_MEMINFO_ZRAM.getSharedPrefKey().equals(key)) {
            if (mMemInfoView != null) {
                mMemInfoView.refresh();
            }
        }
    }

    /**
     * Set listener for callbacks on action button taps.
     *
     * @param callbacks for callbacks, or {@code null} to clear the listener.
     */
    public void setCallbacks(T callbacks) {
        mCallbacks = callbacks;
    }

    @Override
    public void onClick(View view) {
        if (mCallbacks == null) {
            return;
        }
        int id = view.getId();
        if (id == R.id.action_screenshot) {
            mCallbacks.onScreenshot();
        } else if (id == R.id.action_split) {
            mCallbacks.onSplit();
        } else if (id == R.id.action_save_app_pair) {
            mCallbacks.onSaveAppPair();
        }
    }

    @Override
    protected void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        updateVerticalMargin(DisplayController.getNavigationMode(getContext()));
    }

    @Override
    public void setInsets(Rect insets) {
        mInsets.set(insets);
        updateVerticalMargin(DisplayController.getNavigationMode(getContext()));
        updatePadding();
    }

    public void updateHiddenFlags(@ActionsHiddenFlags int visibilityFlags, boolean enable) {
        if (enable) {
            mHiddenFlags |= visibilityFlags;
        } else {
            mHiddenFlags &= ~visibilityFlags;
        }
        boolean isHidden = mHiddenFlags != 0;
        mAlphaProperties[INDEX_HIDDEN_FLAGS_ALPHA].updateValue(isHidden ? 0 : 1);
    }

    /**
     * Whether the single-task action row (screenshot / split / clear all) is actually shown.
     * The row is hidden by any of the {@link ActionsHiddenFlags} and when a grouped task is
     * focused; callers use this to fall back to the carousel "Clear all" button. Not to be
     * confused with {@link #areActionsButtonsVisible()}, which reports the realised visibility of
     * the buttons themselves.
     */
    public boolean isSingleTaskActionsRowShown() {
        return mHiddenFlags == 0 && !mIsGroupedTask;
    }

    /**
     * Updates the proper disabled flag to indicate whether OverviewActionsView should be enabled.
     * Ignores DISABLED_ROTATED flag for determining enabled. Flag is used to enable/disable
     * buttons individually, currently done for select button in subclass.
     *
     * @param disabledFlags The flag to update.
     * @param enable        Whether to enable the disable flag: True will cause view to be disabled.
     */
    public void updateDisabledFlags(@ActionsDisabledFlags int disabledFlags, boolean enable) {
        if (enable) {
            mDisabledFlags |= disabledFlags;
        } else {
            mDisabledFlags &= ~disabledFlags;
        }
        boolean isEnabled = (mDisabledFlags & ~DISABLED_ROTATED) == 0;
        LayoutUtils.setViewEnabled(this, isEnabled);
    }

    /**
     * Updates a batch of flags to hide and show actions buttons when a grouped task (split screen)
     * is focused.
     * @param isGroupedTask True if the focused task is a grouped task.
     * @param canSaveAppPair True if the focused task is a grouped task and can be saved as an app
     *                      pair.
     */
    public void updateForGroupedTask(boolean isGroupedTask, boolean canSaveAppPair) {
        Log.d(TAG, "updateForGroupedTask() called with: isGroupedTask = [" + isGroupedTask
                + "], canSaveAppPair = [" + canSaveAppPair + "]");
        mIsGroupedTask = isGroupedTask;
        mCanSaveAppPair = canSaveAppPair;
        updateActionButtonsVisibility();
    }

    /**
     * Updates a batch of flags to hide and show actions buttons for tablet/non tablet case.
     */
    private void updateForIsTablet() {
        assert mDp != null;
        // Update flags to see if split button should be hidden.
        updateSplitButtonHiddenFlags(FLAG_SMALL_SCREEN_HIDE_SPLIT,
                !mDp.getDeviceProperties().isLargeScreen() ||
                getContext().getSystemService(ActivityManager.class).isLowRamDevice());
        updateActionButtonsVisibility();
    }

    private void updateActionButtonsVisibility() {
        if (mDp == null) {
            return;
        }
        boolean showSingleTaskActions = !mIsGroupedTask;
        boolean showGroupActions = mIsGroupedTask && mDp.getDeviceProperties().isLargeScreen()
                && mCanSaveAppPair
                && !getContext().getSystemService(ActivityManager.class).isLowRamDevice();
        Log.d(TAG, "updateActionButtonsVisibility() called: showSingleTaskActions = ["
                + showSingleTaskActions + "], showGroupActions = [" + showGroupActions + "]");
        getActionsAlphas().get(INDEX_GROUPED_ALPHA).setValue(showSingleTaskActions ? 1 : 0);
        getGroupActionsAlphas().get(INDEX_GROUPED_ALPHA).setValue(showGroupActions ? 1 : 0);
    }

    /**
     * Updates flags to hide and show actions buttons for 1p/3p launchers.
     */
    public void updateFor3pLauncher(boolean is3pLauncher) {
        getGroupActionsAlphas().get(INDEX_3P_LAUNCHER).setValue(is3pLauncher ? 0 : 1);
    }

    private MultiValueAlpha getActionsAlphas() {
        return mMultiValueAlphas[ACTIONS_ALPHAS];
    }

    private MultiValueAlpha getGroupActionsAlphas() {
        return mMultiValueAlphas[GROUP_ACTIONS_ALPHAS];
    }

    /**
     * Updates the proper flags to indicate whether the "Split screen" button should be hidden.
     *
     * @param flag   The flag to update.
     * @param enable Whether to enable the hidden flag: True will cause view to be hidden.
     */
    void updateSplitButtonHiddenFlags(@SplitButtonHiddenFlags int flag,
            boolean enable) {
        if (mSplitButton == null) return;
        if (enable) {
            mSplitButtonHiddenFlags |= flag;
        } else {
            mSplitButtonHiddenFlags &= ~flag;
        }
        int desiredVisibility = mSplitButtonHiddenFlags == 0 ? VISIBLE : GONE;
        if (mSplitButton.getVisibility() != desiredVisibility) {
            mSplitButton.setVisibility(desiredVisibility);
            mActionButtons.requestLayout();
        }
    }

    public AnimatedFloat getContentAlpha() {
        return mAlphaProperties[INDEX_CONTENT_ALPHA];
    }

    public AnimatedFloat getVisibilityAlpha() {
        return mAlphaProperties[INDEX_VISIBILITY_ALPHA];
    }

    public AnimatedFloat getFullscreenAlpha() {
        return mAlphaProperties[INDEX_FULLSCREEN_ALPHA];
    }

    public AnimatedFloat getShareTargetAlpha() {
        return mAlphaProperties[INDEX_SHARE_TARGET_ALPHA];
    }

    public AnimatedFloat getIndexScrollAlpha() {
        return mAlphaProperties[INDEX_SCROLL_ALPHA];
    }

    /**
     * Returns the visibility of the overview actions buttons.
     */
    public boolean areActionsButtonsVisible() {
        return mActionButtons.getVisibility() == View.VISIBLE
                || mSaveAppPairButton.getVisibility() == View.VISIBLE;
    }

    /**
     * Offsets OverviewActionsView horizontal position based on 3 button nav container in taskbar.
     */
    private void updatePadding() {
        // If taskbar is in overview, overview action has dedicated space above nav buttons
        setPadding(mInsets.left, 0, mInsets.right, 0);
    }

    /** Updates vertical margins for different navigation mode or configuration changes. */
    public void updateVerticalMargin(NavigationMode mode) {
        updateActionBarPosition(mActionButtons);
        updateActionBarPosition(mSaveAppPairButton);
        updateMemInfoPosition();
    }

    /** Positions actions buttons according to device settings and insets. */
    private void updateActionBarPosition(View actionBar) {
        if (mDp == null) {
            return;
        }

        LayoutParams actionParams = (LayoutParams) actionBar.getLayoutParams();
        actionParams.setMargins(
                actionParams.leftMargin, mDp.getOverviewProfile().getActionsTopMarginPx(),
                actionParams.rightMargin, getBottomMargin());
    }

    private int getBottomMargin() {
        if (mDp == null) {
            return 0;
        }

        if (mDp.getDeviceProperties().isLargeScreen()) {
            int modalTaskbarHeight = mDp.getTaskbarProfile().isTransientTaskbar()
                    ? mDp.getTaskbarProfile().getStashedTaskbarHeight()
                    : mDp.getTaskbarProfile().getHeight();
            return modalTaskbarHeight + mDp.getOverviewProfile().getActionsTopMarginPx();
        }

        // Align to bottom of task Rect.
        return mDp.getDeviceProperties().getHeightPx()
                - mTaskSize.bottom
                - mDp.getOverviewProfile().getActionsTopMarginPx()
                - mDp.getOverviewProfile().getActionsHeight();
    }

    /**
     * Updates device profile and task size for this view to draw with.
     */
    public void updateDimension(DeviceProfile dp, Rect taskSize) {
        mDp = dp;
        mTaskSize.set(taskSize);
        updateVerticalMargin(DisplayController.getNavigationMode(getContext()));
        updateForIsTablet();

        requestLayout();

        int splitIconRes = dp.getSysuiProfile().isLeftRightSplit()
                ? R.drawable.ic_split_horizontal
                : R.drawable.ic_split_vertical;
        mSplitButton.setCompoundDrawablesRelativeWithIntrinsicBounds(splitIconRes, 0, 0, 0);

        int appPairIconRes = dp.getSysuiProfile().isLeftRightSplit()
                ? R.drawable.ic_save_app_pair_left_right
                : R.drawable.ic_save_app_pair_up_down;
        mSaveAppPairButton.setCompoundDrawablesRelativeWithIntrinsicBounds(
                appPairIconRes, 0, 0, 0);
    }
}
