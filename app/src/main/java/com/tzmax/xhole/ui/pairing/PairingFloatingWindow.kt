package com.tzmax.xhole.ui.pairing

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.PixelFormat
import android.os.Build
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.TextView
import androidx.core.content.ContextCompat
import com.tzmax.xhole.R
import com.tzmax.xhole.core.bridge.PairingSessionPhase
import com.tzmax.xhole.core.bridge.WirelessPairingUiState
import com.tzmax.xhole.databinding.ViewPairingBubbleBinding
import com.tzmax.xhole.databinding.ViewPairingOverlayBinding
import kotlin.math.hypot

/**
 * Draggable, minimizable floating overlay for entering Wireless ADB pairing codes
 * directly above Android's "Pair device with pairing code" dialog without leaving Settings.
 *
 * Defaults to a non-focus-stealing built-in numeric keypad (FLAG_NOT_FOCUSABLE) so OEM ROMs
 * never dismiss or cover the system pairing dialog; also offers a 1-tap toggle to system IME
 * when users want to paste or use their regular keyboard.
 */
class PairingFloatingWindow(
    serviceContext: Context,
    private val onSubmitPair: (portRaw: String, codeRaw: String) -> Unit,
    private val onReturnToApp: () -> Unit,
    private val onCloseOverlay: () -> Unit,
    private val onFinishAndStop: () -> Unit,
    private val onVisibilityChanged: (visible: Boolean, minimized: Boolean) -> Unit
) {

    private enum class ActiveField {
        PORT,
        CODE
    }

    private val themedContext: Context = ContextThemeWrapper(serviceContext, R.style.Theme_Xhole)
    private val windowManager: WindowManager =
        serviceContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val imm: InputMethodManager? =
        serviceContext.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
    private val touchSlop: Int = ViewConfiguration.get(themedContext).scaledTouchSlop

    private var expandedBinding: ViewPairingOverlayBinding? = null
    private var bubbleBinding: ViewPairingBubbleBinding? = null
    private var activeView: View? = null
    private var activeParams: WindowManager.LayoutParams? = null

    private var isVisible: Boolean = false
    private var isMinimized: Boolean = false
    private var useSystemIme: Boolean = false
    private var activeField: ActiveField = ActiveField.CODE

    private var savedPortText: String = ""
    private var savedCodeText: String = ""
    private var userEditedPort: Boolean = false
    private var lastAutoFilledPort: Int? = null
    private var lastAutoExpandedPort: Int? = null
    private var isUpdatingProgrammatically: Boolean = false
    private var latestState: WirelessPairingUiState = WirelessPairingUiState()

    private var expandedX: Int? = null
    private var expandedY: Int? = null
    private var bubbleX: Int? = null
    private var bubbleY: Int? = null

    val showing: Boolean
        get() = isVisible

    val minimized: Boolean
        get() = isVisible && isMinimized

    fun show(startMinimized: Boolean = false, currentState: WirelessPairingUiState): Boolean {
        latestState = currentState
        if (!WirelessSettingsNavigator.canDrawOverlays(themedContext)) {
            return false
        }

        if (isVisible) {
            if (isMinimized != startMinimized) {
                if (startMinimized) minimize() else expand()
            } else {
                render(currentState)
            }
            return true
        }

        isVisible = true
        isMinimized = startMinimized
        useSystemIme = false

        val attached = if (startMinimized) {
            attachBubbleView()
        } else {
            attachExpandedView()
        }
        if (!attached) {
            isVisible = false
            isMinimized = false
            onVisibilityChanged(false, false)
            return false
        }

        render(currentState)
        onVisibilityChanged(true, isMinimized)
        return true
    }

    fun hide() {
        if (!isVisible && activeView == null) return
        hideKeyboardFromCurrentView()
        detachActiveView()
        isVisible = false
        isMinimized = false
        useSystemIme = false
        onVisibilityChanged(false, false)
    }

    fun minimize() {
        if (!isVisible || isMinimized) return
        saveCurrentExpandedInputs()
        hideKeyboardFromCurrentView()
        useSystemIme = false
        detachActiveView()
        isMinimized = true
        if (attachBubbleView()) {
            render(latestState)
            onVisibilityChanged(true, true)
        } else {
            isVisible = false
            isMinimized = false
            onVisibilityChanged(false, false)
        }
    }

    fun expand() {
        if (!isVisible || !isMinimized) return
        detachActiveView()
        isMinimized = false
        useSystemIme = false
        if (attachExpandedView()) {
            render(latestState)
            onVisibilityChanged(true, false)
        } else {
            isVisible = false
            isMinimized = false
            onVisibilityChanged(false, false)
        }
    }

    fun render(state: WirelessPairingUiState) {
        latestState = state
        syncDiscoveredPort(state)

        // Automatically expand once when a brand-new pairing service is found while minimized
        val discoveredPort = state.discoveredService?.port
        if (isVisible &&
            isMinimized &&
            discoveredPort != null &&
            discoveredPort != lastAutoExpandedPort &&
            state.phase is PairingSessionPhase.ServiceFound
        ) {
            lastAutoExpandedPort = discoveredPort
            expand()
            return
        }

        if (!isVisible) return

        if (isMinimized) {
            renderBubble(state)
        } else {
            renderExpanded(state)
        }
    }

    private fun syncDiscoveredPort(state: WirelessPairingUiState) {
        val discoveredPort = state.discoveredService?.port
        if (discoveredPort != null) {
            val portChangedToNewDialog = lastAutoFilledPort != null && lastAutoFilledPort != discoveredPort
            if (!userEditedPort || savedPortText.isBlank()) {
                savedPortText = discoveredPort.toString()
                lastAutoFilledPort = discoveredPort
                userEditedPort = false
                if (portChangedToNewDialog) {
                    savedCodeText = ""
                }
                if (activeField == ActiveField.PORT) {
                    activeField = ActiveField.CODE
                }
                expandedBinding?.let { b ->
                    isUpdatingProgrammatically = true
                    b.etOverlayPort.setText(savedPortText)
                    b.etOverlayPort.setSelection(savedPortText.length)
                    if (portChangedToNewDialog) {
                        b.etOverlayCode.setText("")
                    }
                    isUpdatingProgrammatically = false
                    applyActiveFieldStyling(b)
                }
            }
        } else {
            // Service lost: clear auto-filled port only if user didn't manually type one
            if (!userEditedPort && lastAutoFilledPort != null && savedPortText == lastAutoFilledPort.toString()) {
                savedPortText = ""
                lastAutoFilledPort = null
                expandedBinding?.let { b ->
                    isUpdatingProgrammatically = true
                    b.etOverlayPort.setText("")
                    isUpdatingProgrammatically = false
                }
            }
        }
    }

    private fun attachExpandedView(): Boolean {
        val inflater = LayoutInflater.from(themedContext)
        val b = ViewPairingOverlayBinding.inflate(inflater)
        expandedBinding = b

        val dm = themedContext.resources.displayMetrics
        val cardWidthPx = dpToPx(312)
        val defaultX = ((dm.widthPixels - cardWidthPx) / 2).coerceAtLeast(dpToPx(8))
        val defaultY = getStatusBarHeight() + dpToPx(14)

        val lp = createBaseLayoutParams(
            x = expandedX ?: defaultX,
            y = expandedY ?: defaultY,
            focusable = false
        )

        setupExpandedInteractions(b)
        restoreExpandedInputs(b)
        applyActiveFieldStyling(b)
        applyImeModeUi(b, focusable = false)

        return attachViewSafely(b.root, lp)
    }

    private fun attachBubbleView(): Boolean {
        val inflater = LayoutInflater.from(themedContext)
        val b = ViewPairingBubbleBinding.inflate(inflater)
        bubbleBinding = b

        val dm = themedContext.resources.displayMetrics
        val defaultX = (dm.widthPixels - dpToPx(148)).coerceAtLeast(dpToPx(12))
        val defaultY = (dm.heightPixels * 0.20f).toInt().coerceAtLeast(getStatusBarHeight() + dpToPx(16))

        val lp = createBaseLayoutParams(
            x = bubbleX ?: defaultX,
            y = bubbleY ?: defaultY,
            focusable = false
        )

        setupDragTouchListener(
            touchTarget = b.root,
            isBubble = true,
            onTap = { expand() }
        )

        return attachViewSafely(b.root, lp)
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupExpandedInteractions(b: ViewPairingOverlayBinding) {
        setupDragTouchListener(
            touchTarget = b.layoutOverlayHeader,
            isBubble = false,
            onTap = null
        )

        // Tap outside exits system IME focus mode so Settings stays responsive
        b.root.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_OUTSIDE && useSystemIme) {
                setSystemImeMode(false)
            }
            false
        }

        b.btnOverlayMinimize.setOnClickListener { minimize() }
        b.btnOverlayClose.setOnClickListener { onCloseOverlay() }
        b.btnOverlayImeToggle.setOnClickListener { setSystemImeMode(!useSystemIme) }

        val selectPort: (View) -> Unit = {
            activeField = ActiveField.PORT
            applyActiveFieldStyling(b)
            if (useSystemIme) {
                focusEditTextForIme(b.etOverlayPort)
            }
        }
        val selectCode: (View) -> Unit = {
            activeField = ActiveField.CODE
            applyActiveFieldStyling(b)
            if (useSystemIme) {
                focusEditTextForIme(b.etOverlayCode)
            }
        }

        b.boxOverlayPort.setOnClickListener(selectPort)
        b.etOverlayPort.setOnClickListener(selectPort)
        b.boxOverlayCode.setOnClickListener(selectCode)
        b.etOverlayCode.setOnClickListener(selectCode)

        b.etOverlayPort.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                activeField = ActiveField.PORT
                applyActiveFieldStyling(b)
            }
        }
        b.etOverlayCode.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) {
                activeField = ActiveField.CODE
                applyActiveFieldStyling(b)
            }
        }

        b.etOverlayPort.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString().orEmpty()
                savedPortText = text
                if (!isUpdatingProgrammatically) {
                    userEditedPort = text.isNotEmpty()
                    updatePortTag(b, latestState)
                }
            }
        })

        b.etOverlayCode.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                savedCodeText = s?.toString().orEmpty()
            }
        })

        b.etOverlayCode.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitCurrentInputs()
                true
            } else {
                false
            }
        }

        val digitKeys = listOf(
            b.key0 to "0",
            b.key1 to "1",
            b.key2 to "2",
            b.key3 to "3",
            b.key4 to "4",
            b.key5 to "5",
            b.key6 to "6",
            b.key7 to "7",
            b.key8 to "8",
            b.key9 to "9"
        )
        digitKeys.forEach { (view, digit) ->
            view.setOnClickListener { appendDigit(digit) }
        }
        b.keyBackspace.setOnClickListener { backspaceActiveField() }
        b.keyClear.setOnClickListener { clearActiveField() }

        b.btnOverlayPair.setOnClickListener { submitCurrentInputs() }
        b.btnOverlayReturnApp.setOnClickListener { onReturnToApp() }
        b.btnOverlayDoneClose.setOnClickListener { onFinishAndStop() }
    }

    private fun restoreExpandedInputs(b: ViewPairingOverlayBinding) {
        isUpdatingProgrammatically = true
        b.etOverlayPort.setText(savedPortText)
        b.etOverlayPort.setSelection(savedPortText.length)
        b.etOverlayCode.setText(savedCodeText)
        b.etOverlayCode.setSelection(savedCodeText.length)
        isUpdatingProgrammatically = false

        activeField = if (savedPortText.isBlank()) ActiveField.PORT else ActiveField.CODE
    }

    private fun saveCurrentExpandedInputs() {
        expandedBinding?.let { b ->
            savedPortText = b.etOverlayPort.text?.toString().orEmpty()
            savedCodeText = b.etOverlayCode.text?.toString().orEmpty()
        }
    }

    private fun appendDigit(digit: String) {
        val b = expandedBinding ?: return
        when (activeField) {
            ActiveField.PORT -> {
                val current = b.etOverlayPort.text?.toString().orEmpty()
                if (current.length >= 5) return
                val updated = current + digit
                b.etOverlayPort.setText(updated)
                b.etOverlayPort.setSelection(updated.length)
            }
            ActiveField.CODE -> {
                val current = b.etOverlayCode.text?.toString().orEmpty()
                if (current.length >= 6) return
                val updated = current + digit
                b.etOverlayCode.setText(updated)
                b.etOverlayCode.setSelection(updated.length)
            }
        }
    }

    private fun backspaceActiveField() {
        val b = expandedBinding ?: return
        val target = if (activeField == ActiveField.PORT) b.etOverlayPort else b.etOverlayCode
        val current = target.text?.toString().orEmpty()
        if (current.isEmpty()) return
        val updated = current.dropLast(1)
        target.setText(updated)
        target.setSelection(updated.length)
    }

    private fun clearActiveField() {
        val b = expandedBinding ?: return
        val target = if (activeField == ActiveField.PORT) b.etOverlayPort else b.etOverlayCode
        target.setText("")
    }

    private fun submitCurrentInputs() {
        saveCurrentExpandedInputs()
        if (useSystemIme) {
            setSystemImeMode(false)
        }
        onSubmitPair(savedPortText, savedCodeText)
    }

    private fun setSystemImeMode(enabled: Boolean) {
        val b = expandedBinding ?: return
        val view = activeView ?: return
        val lp = activeParams ?: return
        if (useSystemIme == enabled) return
        useSystemIme = enabled

        if (!enabled) {
            hideKeyboardFromCurrentView()
        }

        lp.flags = if (enabled) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        lp.softInputMode = if (enabled) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_PAN or
                WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_STATE_UNCHANGED
        }

        runCatching { windowManager.updateViewLayout(view, lp) }
        applyImeModeUi(b, focusable = enabled)

        if (enabled) {
            val target = if (activeField == ActiveField.PORT) b.etOverlayPort else b.etOverlayCode
            focusEditTextForIme(target)
        }
    }

    private fun applyImeModeUi(b: ViewPairingOverlayBinding, focusable: Boolean) {
        b.gridOverlayKeypad.visibility = if (focusable) View.GONE else View.VISIBLE
        b.btnOverlayImeToggle.setText(
            if (focusable) R.string.overlay_mode_builtin_keypad else R.string.overlay_mode_system_ime
        )
        configureEditTextMode(b.etOverlayPort, focusable)
        configureEditTextMode(b.etOverlayCode, focusable)
    }

    private fun configureEditTextMode(editText: EditText, focusable: Boolean) {
        editText.isFocusable = focusable
        editText.isFocusableInTouchMode = focusable
        editText.isCursorVisible = focusable
        editText.showSoftInputOnFocus = focusable
    }

    private fun focusEditTextForIme(editText: EditText) {
        editText.requestFocus()
        editText.setSelection(editText.text?.length ?: 0)
        editText.post {
            imm?.showSoftInput(editText, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    private fun hideKeyboardFromCurrentView() {
        val token = activeView?.windowToken ?: return
        imm?.hideSoftInputFromWindow(token, 0)
    }

    private fun applyActiveFieldStyling(b: ViewPairingOverlayBinding) {
        b.boxOverlayPort.setBackgroundResource(
            if (activeField == ActiveField.PORT) R.drawable.bg_overlay_field_active
            else R.drawable.bg_overlay_field
        )
        b.boxOverlayCode.setBackgroundResource(
            if (activeField == ActiveField.CODE) R.drawable.bg_overlay_field_active
            else R.drawable.bg_overlay_field
        )
    }

    private fun renderExpanded(state: WirelessPairingUiState) {
        val b = expandedBinding ?: return
        updatePortTag(b, state)

        val phase = state.phase
        val isBusy = phase is PairingSessionPhase.Pairing || phase is PairingSessionPhase.PairedConnecting
        val isCompleted = phase is PairingSessionPhase.Completed

        b.layoutOverlayInputArea.visibility = if (isCompleted) View.GONE else View.VISIBLE
        b.layoutOverlaySuccessArea.visibility = if (isCompleted) View.VISIBLE else View.GONE
        b.btnOverlayImeToggle.visibility = if (isCompleted) View.GONE else View.VISIBLE
        b.progressOverlay.visibility = if (isBusy) View.VISIBLE else View.GONE
        b.btnOverlayPair.isEnabled = !isBusy

        val dotColorRes: Int
        val statusText: String
        val statusColorRes: Int?

        when (phase) {
            is PairingSessionPhase.Completed -> {
                dotColorRes = R.color.status_success
                statusText = themedContext.getString(R.string.overlay_status_completed)
                statusColorRes = R.color.status_success
                b.tvOverlaySuccessMsg.text = phase.message
            }
            is PairingSessionPhase.Pairing -> {
                dotColorRes = R.color.status_warning
                statusText = themedContext.getString(R.string.overlay_status_pairing, phase.port)
                statusColorRes = R.color.status_warning
                b.btnOverlayPair.setText(R.string.overlay_action_pairing_busy)
            }
            is PairingSessionPhase.PairedConnecting -> {
                dotColorRes = R.color.status_success
                statusText = themedContext.getString(R.string.overlay_status_connecting)
                statusColorRes = R.color.status_success
                b.btnOverlayPair.setText(R.string.overlay_action_connecting_busy)
            }
            is PairingSessionPhase.Failed -> {
                dotColorRes = R.color.status_error
                statusText = phase.message
                statusColorRes = R.color.status_error
                b.btnOverlayPair.setText(R.string.overlay_action_pair)
            }
            is PairingSessionPhase.ServiceFound -> {
                dotColorRes = R.color.status_success
                statusText = themedContext.getString(
                    R.string.overlay_status_service_found,
                    phase.service.port
                )
                statusColorRes = R.color.status_success
                b.btnOverlayPair.setText(R.string.overlay_action_pair)
            }
            PairingSessionPhase.Searching,
            PairingSessionPhase.Idle -> {
                dotColorRes = R.color.status_warning
                statusText = themedContext.getString(R.string.overlay_status_searching)
                statusColorRes = null
                b.btnOverlayPair.setText(R.string.overlay_action_pair)
            }
        }

        b.viewOverlayDot.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(themedContext, dotColorRes))
        b.tvOverlayStatus.text = statusText
        if (statusColorRes != null) {
            b.tvOverlayStatus.setTextColor(ContextCompat.getColor(themedContext, statusColorRes))
        } else {
            b.tvOverlayStatus.setTextColor(resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
    }

    private fun renderBubble(state: WirelessPairingUiState) {
        val b = bubbleBinding ?: return
        val (dotColorRes, label) = when (val phase = state.phase) {
            is PairingSessionPhase.ServiceFound ->
                R.color.status_success to themedContext.getString(
                    R.string.overlay_bubble_found,
                    phase.service.port
                )
            is PairingSessionPhase.Pairing ->
                R.color.status_warning to themedContext.getString(R.string.overlay_bubble_pairing)
            is PairingSessionPhase.PairedConnecting ->
                R.color.status_success to themedContext.getString(R.string.overlay_bubble_connecting)
            is PairingSessionPhase.Completed ->
                R.color.status_success to themedContext.getString(R.string.overlay_bubble_completed)
            is PairingSessionPhase.Failed ->
                R.color.status_error to themedContext.getString(R.string.overlay_bubble_failed)
            PairingSessionPhase.Searching,
            PairingSessionPhase.Idle ->
                R.color.status_warning to themedContext.getString(R.string.overlay_bubble_searching)
        }
        b.viewBubbleDot.backgroundTintList =
            ColorStateList.valueOf(ContextCompat.getColor(themedContext, dotColorRes))
        b.tvBubbleLabel.text = label
    }

    private fun updatePortTag(b: ViewPairingOverlayBinding, state: WirelessPairingUiState) {
        val autoPort = state.discoveredService?.port
        val currentPort = b.etOverlayPort.text?.toString()?.trim()
        val isAuto = autoPort != null && currentPort == autoPort.toString() && !userEditedPort
        b.tvOverlayPortTag.setText(
            if (isAuto) R.string.overlay_port_tag_auto else R.string.overlay_port_tag_manual
        )
        val color = if (isAuto) {
            ContextCompat.getColor(themedContext, R.color.status_success)
        } else {
            resolveAttrColor(com.google.android.material.R.attr.colorOnSurfaceVariant)
        }
        b.tvOverlayPortTag.setTextColor(color)
    }

    private fun createBaseLayoutParams(x: Int, y: Int, focusable: Boolean): WindowManager.LayoutParams {
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }
        val flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        return WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            type,
            flags,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
        }
    }

    private fun attachViewSafely(view: View, lp: WindowManager.LayoutParams): Boolean {
        return runCatching {
            windowManager.addView(view, lp)
            activeView = view
            activeParams = lp
            true
        }.onFailure { error ->
            Log.e(TAG, "Failed to attach floating pairing window", error)
            expandedBinding = null
            bubbleBinding = null
            activeView = null
            activeParams = null
        }.getOrDefault(false)
    }

    private fun detachActiveView() {
        val view = activeView
        if (view != null) {
            runCatching { windowManager.removeViewImmediate(view) }
                .onFailure { runCatching { windowManager.removeView(view) } }
        }
        activeView = null
        activeParams = null
        expandedBinding = null
        bubbleBinding = null
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupDragTouchListener(
        touchTarget: View,
        isBubble: Boolean,
        onTap: (() -> Unit)?
    ) {
        var downRawX = 0f
        var downRawY = 0f
        var startX = 0
        var startY = 0
        var dragging = false

        touchTarget.setOnTouchListener { _, event ->
            val lp = activeParams ?: return@setOnTouchListener false
            val root = activeView ?: return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    startX = lp.x
                    startY = lp.y
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = event.rawX - downRawX
                    val dy = event.rawY - downRawY
                    if (!dragging && hypot(dx.toDouble(), dy.toDouble()) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        val dm = themedContext.resources.displayMetrics
                        val maxX = (dm.widthPixels - root.width).coerceAtLeast(0)
                        val maxY = (dm.heightPixels - root.height).coerceAtLeast(0)
                        lp.x = (startX + dx.toInt()).coerceIn(0, maxX)
                        lp.y = (startY + dy.toInt()).coerceIn(0, maxY)
                        if (isBubble) {
                            bubbleX = lp.x
                            bubbleY = lp.y
                        } else {
                            expandedX = lp.x
                            expandedY = lp.y
                        }
                        runCatching { windowManager.updateViewLayout(root, lp) }
                    }
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!dragging) {
                        onTap?.invoke()
                    }
                    true
                }
                else -> false
            }
        }
    }

    private fun getStatusBarHeight(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val topInset = runCatching {
                windowManager.currentWindowMetrics.windowInsets
                    .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                    .top
            }.getOrDefault(0)
            if (topInset > 0) return topInset
        }
        return dpToPx(32)
    }

    private fun dpToPx(dp: Int): Int {
        return (dp * themedContext.resources.displayMetrics.density).toInt()
    }

    private fun resolveAttrColor(attrRes: Int): Int {
        val typedArray = themedContext.obtainStyledAttributes(intArrayOf(attrRes))
        return try {
            typedArray.getColor(0, ContextCompat.getColor(themedContext, R.color.badge_neutral))
        } finally {
            typedArray.recycle()
        }
    }

    companion object {
        private const val TAG = "PairingFloatingWindow"
    }
}
