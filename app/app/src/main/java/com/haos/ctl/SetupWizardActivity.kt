package com.haos.ctl

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.interpolator.view.animation.FastOutSlowInInterpolator
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.progressindicator.LinearProgressIndicator
import rikka.shizuku.Shizuku

/**
 * 5-step visual one-click setup & repair wizard backed by contract v3.1:
 * - Step 1 (STEP_MODE): Passive launch-mode self-detection (Root vs Non-Root), pros/cons,
 *                       strict single-mode authorization wait, and broken-permission recovery
 * - Step 2 (STEP_PREFLIGHT): Environment preflight & existing haos.img protection policy
 * - Step 3 (STEP_IMAGE): Online/local HAOS image source & recommended parameters
 * - Step 4 (STEP_DEPLOY): Live S1–S6 progress dashboard, download throughput, collapsible logs
 * - Step 5 (STEP_BOOT): First-boot milestone watch (`boot.stage`), open HA / main shell
 */
class SetupWizardActivity : BaseActivity(), StatusStore.Listener {

    private val handler = Handler(Looper.getMainLooper())
    private var currentStep = STEP_MODE
    private var fromSettings = false
    private var brokenModeWire: String? = null
    private var brokenReasonText: String? = null

    // Stepper & top chrome
    private lateinit var btnSkip: MaterialButton
    private lateinit var pbWizardStep: LinearProgressIndicator
    private lateinit var stepLabels: List<TextView>
    private lateinit var stepContainers: List<View>

    // Step 1 (Mode Selection) views
    private lateinit var cardAuthBroken: View
    private lateinit var tvAuthBrokenReason: TextView
    private lateinit var tvModeDeviceInfo: TextView
    private lateinit var tvTermuxPrereqBadge: TextView
    private lateinit var tvTermuxPrereqDesc: TextView
    private lateinit var llTermuxPrereqDownload: View
    private lateinit var btnPrereqOpenTermux: MaterialButton
    private lateinit var cardModeRoot: View
    private lateinit var rbModeRoot: RadioButton
    private lateinit var tvRootAvailBadge: TextView
    private lateinit var tvRootDetectDetail: TextView
    private lateinit var cardModeNonRoot: View
    private lateinit var rbModeNonRoot: RadioButton
    private lateinit var tvNonRootAvailBadge: TextView
    private lateinit var tvNonRootDetectDetail: TextView
    private lateinit var cardModeShizuku: View
    private lateinit var tvModeShizukuBadge: TextView
    private lateinit var tvModeShizukuDesc: TextView
    private lateinit var btnModeShizukuAction: MaterialButton
    private lateinit var tvModeShizukuResult: TextView
    private lateinit var cardModeTermuxMissing: View
    private lateinit var cardModeNonRootGuide: View
    private lateinit var cbModeTermuxCmdDone: CheckBox
    private lateinit var tvModeNonRootChecklist: TextView
    private lateinit var tvModeNonRootCmd: TextView
    private lateinit var llModeAuthStatus: View
    private lateinit var pbModeAuth: ProgressBar
    private lateinit var tvModeAuthMsg: TextView
    private lateinit var btnStepModeConfirm: MaterialButton

    // Step 2 (Preflight) views
    private lateinit var tvModeBadge: TextView
    private lateinit var tvDeviceSummary: TextView
    private lateinit var tvCapsSummary: TextView
    private lateinit var cardTermuxMissing: View
    private lateinit var cardNonRootSetup: View
    private lateinit var btnGrantRunCmd: MaterialButton
    private lateinit var tvNonRootCmd: TextView
    private lateinit var pbPreflight: ProgressBar
    private lateinit var tvPreflightError: TextView
    private lateinit var btnBootstrapScripts: MaterialButton
    private lateinit var llPreflightChecks: LinearLayout
    private lateinit var cardExistingPolicy: View
    private lateinit var tvExistingSummary: TextView
    private lateinit var rgExistingPolicy: RadioGroup
    private lateinit var btnStep1Next: MaterialButton

    // Step 2 views
    private lateinit var cardStep2PolicyNotice: View
    private lateinit var tvStep2PolicyNotice: TextView
    private lateinit var cardImageSource: View
    private lateinit var rgImageSource: RadioGroup
    private lateinit var llOnlineOptions: View
    private lateinit var llLocalOptions: View
    private lateinit var etMirror: EditText
    private lateinit var etImageUrl: EditText
    private lateinit var etImageFile: EditText
    private lateinit var cardStep2Params: View
    private lateinit var tvRecommendedSummary: TextView
    private lateinit var ivAdvParamsChevron: ImageView
    private lateinit var llAdvParamsBody: View
    private lateinit var rowWizSwap: View
    private lateinit var tvWizMemValue: TextView
    private lateinit var tvWizSwapValue: TextView
    private lateinit var swAutoBoot: MaterialSwitch

    // Step 3 views
    private lateinit var tvDeployTitle: TextView
    private lateinit var tvDeployStateBadge: TextView
    private lateinit var tvDeployMsg: TextView
    private lateinit var pbDeployOverall: LinearProgressIndicator
    private lateinit var tvDownloadStats: TextView
    private lateinit var tvDeployError: TextView
    private lateinit var llDeployStages: LinearLayout
    private lateinit var ivInstallLogChevron: ImageView
    private lateinit var tvInstallLogSummary: TextView
    private lateinit var frameInstallLog: View
    private lateinit var svInstallLog: ScrollView
    private lateinit var tvInstallLog: TextView
    private lateinit var btnInstallCancel: MaterialButton
    private lateinit var btnStep3Back: MaterialButton
    private lateinit var btnInstallResume: MaterialButton
    private lateinit var btnStep3Next: MaterialButton

    // Step 4 views
    private lateinit var tvBootTitle: TextView
    private lateinit var tvBootHttpBadge: TextView
    private lateinit var tvBootSummary: TextView
    private lateinit var btnBootStart: MaterialButton
    private lateinit var llBootMilestones: LinearLayout
    private lateinit var btnOpenHa: MaterialButton
    private lateinit var btnEnterMain: MaterialButton

    // State
    private var selectedLaunchMode: TransportMode = TransportMode.ROOT
    private var lastModeProbe: SetupWizardLogic.ModeProbe? = null
    private var nonRootCmdConfirmed = false
    private var modeAuthorizing = false
    private var shizukuRunningAction = false
    private var pendingContinueAfterTermuxPerm = false

    private val shizukuPermListener = Shizuku.OnRequestPermissionResultListener { requestCode, grantResult ->
        if (requestCode != REQ_SHIZUKU_PERM || isFinishing || isDestroyed) return@OnRequestPermissionResultListener
        runOnUiThread {
            if (grantResult == PackageManager.PERMISSION_GRANTED) {
                executeShizukuOptimizations()
            } else {
                shizukuRunningAction = false
                tvModeShizukuResult.visibility = View.VISIBLE
                tvModeShizukuResult.text = "未授予 Shizuku 权限，你仍可正常使用标准非 Root 模式。"
                lastModeProbe?.let { renderModeSelectionUi(it) }
            }
        }
    }

    private var preflight: InstallPreflight? = null
    private var capabilities: CapabilitySet? = null
    private var selectedMemMb = 2048
    private var selectedSwapMb = 0
    private var advParamsExpanded = false
    private var advParamsAnimator: ValueAnimator? = null

    private var installPolling = false
    private var installLogExpanded = false
    private var installLogAnimator: ValueAnimator? = null
    private var installLogOffset = -1L
    private val installLogBuf = StringBuilder()
    private var installHighlightGen = 0
    private var lastBytesDone = 0L
    private var lastBytesAtMs = 0L
    private var currentSpeedBps = 0L
    private var lastInstallStatus: InstallStatus? = null
    private var bootStartedAutomatically = false
    private var lastStatus: Status? = null
    private lateinit var logPalette: LogHighlight.Palette

    private val pickLocalImageLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        val resolved = runCatching {
            val docId = DocumentsContract.getDocumentId(uri)
            SetupWizardLogic.resolveExternalStoragePath(uri.authority, docId)
        }.getOrNull()
        if (resolved != null) {
            etImageFile.setText(resolved)
        } else {
            Toast.makeText(
                this,
                "无法自动映射该 URI，请手动输入 Termux 可读路径（如 /sdcard/Download/...）",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private val pollInstallRunnable = object : Runnable {
        override fun run() {
            if (!installPolling || isFinishing || isDestroyed) return
            fetchInstallTick()
            handler.postDelayed(this, INSTALL_POLL_MS)
        }
    }

    private val pollBootRunnable = object : Runnable {
        override fun run() {
            if (currentStep != STEP_BOOT || isFinishing || isDestroyed) return
            StatusStore.refresh()
            handler.postDelayed(this, BOOT_POLL_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_setup_wizard)

        fromSettings = intent?.getBooleanExtra(EXTRA_FROM_SETTINGS, false) == true
        val resumeRunning = intent?.getBooleanExtra(EXTRA_RESUME_RUNNING, false) == true
        brokenModeWire = intent?.getStringExtra(EXTRA_BROKEN_MODE)
        brokenReasonText = intent?.getStringExtra(EXTRA_BROKEN_REASON)
        val requestedStep = intent?.getIntExtra(EXTRA_START_STEP, STEP_MODE) ?: STEP_MODE

        logPalette = LogHighlight.Palette(
            timestamp = ContextCompat.getColor(this, R.color.log_ts),
            info = ContextCompat.getColor(this, R.color.log_info),
            warn = ContextCompat.getColor(this, R.color.log_warn),
            error = ContextCompat.getColor(this, R.color.log_error),
            process = ContextCompat.getColor(this, R.color.log_proc),
            http = ContextCompat.getColor(this, R.color.log_http)
        )

        bindViews()
        bindListeners()
        runPassiveModeProbe(initialSelection = true)

        when {
            resumeRunning -> {
                goToStep(STEP_DEPLOY)
                startInstallPolling()
            }
            requestedStep == STEP_PREFLIGHT && brokenModeWire == null && RootShell.preferredMode() != null -> {
                renderDeviceStaticInfo()
                goToStep(STEP_PREFLIGHT)
                runPreflightCheck(autoBootstrapIfMissing = false)
            }
            else -> {
                goToStep(STEP_MODE)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(EXTRA_RESUME_RUNNING, false) && currentStep != STEP_DEPLOY) {
            goToStep(STEP_DEPLOY)
        }
    }

    override fun onStart() {
        super.onStart()
        StatusStore.addListener(this)
        if (ShizukuHelper.isSystemSupported()) {
            runCatching { Shizuku.addRequestPermissionResultListener(shizukuPermListener) }
        }
        if (currentStep == STEP_MODE && !modeAuthorizing) {
            runPassiveModeProbe(initialSelection = false)
        } else if (currentStep == STEP_DEPLOY) {
            startInstallPolling()
        } else if (currentStep == STEP_BOOT) {
            startBootPolling()
        }
    }

    override fun onStop() {
        if (ShizukuHelper.isSystemSupported()) {
            runCatching { Shizuku.removeRequestPermissionResultListener(shizukuPermListener) }
        }
        stopInstallPolling()
        stopBootPolling()
        StatusStore.removeListener(this)
        super.onStop()
    }

    override fun onDestroy() {
        stopInstallPolling()
        stopBootPolling()
        advParamsAnimator?.cancel()
        installLogAnimator?.cancel()
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onThemeUpdated(palette: ThemePalette) {
        updateStepChrome()
        lastModeProbe?.let { renderModeSelectionUi(it) }
        preflight?.let { renderPreflight(it) }
        lastInstallStatus?.let { renderInstallStatus(it) }
        if (currentStep == STEP_BOOT) renderBootStage(lastStatus)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_TERMUX_PERM) {
            val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
            runPassiveModeProbe(initialSelection = false)
            if (currentStep == STEP_MODE) {
                val shouldVerify = pendingContinueAfterTermuxPerm
                pendingContinueAfterTermuxPerm = false
                if (granted && shouldVerify) {
                    verifyAndCommitNonRootMode()
                } else if (!granted) {
                    modeAuthorizing = false
                    showModeAuthStatus(
                        loading = false,
                        isError = true,
                        message = "未授予 Termux RUN_COMMAND 权限。请在系统弹窗点击允许（或到系统设置 → 应用权限中开启），或改选 Root 模式。"
                    )
                    updateModeConfirmCta()
                }
            } else {
                renderDeviceStaticInfo()
                if (granted) {
                    runPreflightCheck(autoBootstrapIfMissing = true)
                }
            }
        }
    }

    private fun bindViews() {
        btnSkip = findViewById(R.id.btnSkip)
        pbWizardStep = findViewById(R.id.pbWizardStep)
        stepLabels = listOf(
            findViewById(R.id.tvStep0Label),
            findViewById(R.id.tvStep1Label),
            findViewById(R.id.tvStep2Label),
            findViewById(R.id.tvStep3Label),
            findViewById(R.id.tvStep4Label)
        )
        stepContainers = listOf(
            findViewById(R.id.stepModeContainer),
            findViewById(R.id.step1Container),
            findViewById(R.id.step2Container),
            findViewById(R.id.step3Container),
            findViewById(R.id.step4Container)
        )

        btnSkip.text = if (fromSettings) "关闭" else "跳过"

        // Step 1 (Mode Selection)
        cardAuthBroken = findViewById(R.id.cardAuthBroken)
        tvAuthBrokenReason = findViewById(R.id.tvAuthBrokenReason)
        tvModeDeviceInfo = findViewById(R.id.tvModeDeviceInfo)
        tvTermuxPrereqBadge = findViewById(R.id.tvTermuxPrereqBadge)
        tvTermuxPrereqDesc = findViewById(R.id.tvTermuxPrereqDesc)
        llTermuxPrereqDownload = findViewById(R.id.llTermuxPrereqDownload)
        btnPrereqOpenTermux = findViewById(R.id.btnPrereqOpenTermux)
        cardModeRoot = findViewById(R.id.cardModeRoot)
        rbModeRoot = findViewById(R.id.rbModeRoot)
        tvRootAvailBadge = findViewById(R.id.tvRootAvailBadge)
        tvRootDetectDetail = findViewById(R.id.tvRootDetectDetail)
        cardModeNonRoot = findViewById(R.id.cardModeNonRoot)
        rbModeNonRoot = findViewById(R.id.rbModeNonRoot)
        tvNonRootAvailBadge = findViewById(R.id.tvNonRootAvailBadge)
        tvNonRootDetectDetail = findViewById(R.id.tvNonRootDetectDetail)
        cardModeShizuku = findViewById(R.id.cardModeShizuku)
        tvModeShizukuBadge = findViewById(R.id.tvModeShizukuBadge)
        tvModeShizukuDesc = findViewById(R.id.tvModeShizukuDesc)
        btnModeShizukuAction = findViewById(R.id.btnModeShizukuAction)
        tvModeShizukuResult = findViewById(R.id.tvModeShizukuResult)
        cardModeTermuxMissing = findViewById(R.id.cardModeTermuxMissing)
        cardModeNonRootGuide = findViewById(R.id.cardModeNonRootGuide)
        cbModeTermuxCmdDone = findViewById(R.id.cbModeTermuxCmdDone)
        tvModeNonRootChecklist = findViewById(R.id.tvModeNonRootChecklist)
        tvModeNonRootCmd = findViewById(R.id.tvModeNonRootCmd)
        llModeAuthStatus = findViewById(R.id.llModeAuthStatus)
        pbModeAuth = findViewById(R.id.pbModeAuth)
        tvModeAuthMsg = findViewById(R.id.tvModeAuthMsg)
        btnStepModeConfirm = findViewById(R.id.btnStepModeConfirm)

        tvModeNonRootCmd.text = TermuxBootstrap.NON_ROOT_SETUP_CMD
        TypographyApplier.markMonospace(tvModeNonRootCmd)

        if (!brokenReasonText.isNullOrBlank()) {
            cardAuthBroken.visibility = View.VISIBLE
            tvAuthBrokenReason.text = brokenReasonText
        }

        // Step 2 (Preflight)
        tvModeBadge = findViewById(R.id.tvModeBadge)
        tvDeviceSummary = findViewById(R.id.tvDeviceSummary)
        tvCapsSummary = findViewById(R.id.tvCapsSummary)
        cardTermuxMissing = findViewById(R.id.cardTermuxMissing)
        cardNonRootSetup = findViewById(R.id.cardNonRootSetup)
        btnGrantRunCmd = findViewById(R.id.btnGrantRunCmd)
        tvNonRootCmd = findViewById(R.id.tvNonRootCmd)
        pbPreflight = findViewById(R.id.pbPreflight)
        tvPreflightError = findViewById(R.id.tvPreflightError)
        btnBootstrapScripts = findViewById(R.id.btnBootstrapScripts)
        llPreflightChecks = findViewById(R.id.llPreflightChecks)
        cardExistingPolicy = findViewById(R.id.cardExistingPolicy)
        tvExistingSummary = findViewById(R.id.tvExistingSummary)
        rgExistingPolicy = findViewById(R.id.rgExistingPolicy)
        btnStep1Next = findViewById(R.id.btnStep1Next)

        tvNonRootCmd.text = TermuxBootstrap.NON_ROOT_SETUP_CMD
        TypographyApplier.markMonospace(tvNonRootCmd)

        // Step 2
        cardStep2PolicyNotice = findViewById(R.id.cardStep2PolicyNotice)
        tvStep2PolicyNotice = findViewById(R.id.tvStep2PolicyNotice)
        cardImageSource = findViewById(R.id.cardImageSource)
        rgImageSource = findViewById(R.id.rgImageSource)
        llOnlineOptions = findViewById(R.id.llOnlineOptions)
        llLocalOptions = findViewById(R.id.llLocalOptions)
        etMirror = findViewById(R.id.etMirror)
        etImageUrl = findViewById(R.id.etImageUrl)
        etImageFile = findViewById(R.id.etImageFile)
        cardStep2Params = findViewById(R.id.cardStep2Params)
        tvRecommendedSummary = findViewById(R.id.tvRecommendedSummary)
        ivAdvParamsChevron = findViewById(R.id.ivAdvParamsChevron)
        llAdvParamsBody = findViewById(R.id.llAdvParamsBody)
        rowWizSwap = findViewById(R.id.rowWizSwap)
        tvWizMemValue = findViewById(R.id.tvWizMemValue)
        tvWizSwapValue = findViewById(R.id.tvWizSwapValue)
        swAutoBoot = findViewById(R.id.swAutoBoot)

        TypographyApplier.markMonospace(etMirror)
        TypographyApplier.markMonospace(etImageUrl)
        TypographyApplier.markMonospace(etImageFile)

        // Step 3
        tvDeployTitle = findViewById(R.id.tvDeployTitle)
        tvDeployStateBadge = findViewById(R.id.tvDeployStateBadge)
        tvDeployMsg = findViewById(R.id.tvDeployMsg)
        pbDeployOverall = findViewById(R.id.pbDeployOverall)
        tvDownloadStats = findViewById(R.id.tvDownloadStats)
        tvDeployError = findViewById(R.id.tvDeployError)
        llDeployStages = findViewById(R.id.llDeployStages)
        ivInstallLogChevron = findViewById(R.id.ivInstallLogChevron)
        tvInstallLogSummary = findViewById(R.id.tvInstallLogSummary)
        frameInstallLog = findViewById(R.id.frameInstallLog)
        svInstallLog = findViewById(R.id.svInstallLog)
        tvInstallLog = findViewById(R.id.tvInstallLog)
        btnInstallCancel = findViewById(R.id.btnInstallCancel)
        btnStep3Back = findViewById(R.id.btnStep3Back)
        btnInstallResume = findViewById(R.id.btnInstallResume)
        btnStep3Next = findViewById(R.id.btnStep3Next)

        TypographyApplier.markMonospace(tvInstallLog)

        // Step 4
        tvBootTitle = findViewById(R.id.tvBootTitle)
        tvBootHttpBadge = findViewById(R.id.tvBootHttpBadge)
        tvBootSummary = findViewById(R.id.tvBootSummary)
        btnBootStart = findViewById(R.id.btnBootStart)
        llBootMilestones = findViewById(R.id.llBootMilestones)
        btnOpenHa = findViewById(R.id.btnOpenHa)
        btnEnterMain = findViewById(R.id.btnEnterMain)
    }

    private fun bindListeners() {
        findViewById<View>(R.id.btnBack).setOnClickListener { handleBackNavigation() }
        btnSkip.setOnClickListener {
            if (!fromSettings) {
                UiPrefs.setSetupWizardSkipped(this, true)
            }
            finish()
        }

        // Step 1 (Mode Selection)
        findViewById<View>(R.id.btnModeRedetect).setOnClickListener {
            if (!modeAuthorizing) {
                llModeAuthStatus.visibility = View.GONE
                runPassiveModeProbe(initialSelection = false)
            }
        }
        findViewById<View>(R.id.btnPrereqFdroid).setOnClickListener {
            openUrl("https://f-droid.org/packages/com.termux/")
        }
        findViewById<View>(R.id.btnPrereqGithub).setOnClickListener {
            openUrl("https://github.com/termux/termux-app/releases")
        }
        btnPrereqOpenTermux.setOnClickListener { openTermuxApp() }
        btnModeShizukuAction.setOnClickListener { handleShizukuActionClick() }
        cardModeRoot.setOnClickListener {
            if (!modeAuthorizing) selectLaunchMode(TransportMode.ROOT)
        }
        cardModeNonRoot.setOnClickListener {
            if (!modeAuthorizing) selectLaunchMode(TransportMode.TERMUX_NON_ROOT)
        }
        findViewById<View>(R.id.btnModeFdroid).setOnClickListener {
            openUrl("https://f-droid.org/packages/com.termux/")
        }
        findViewById<View>(R.id.btnModeGithub).setOnClickListener {
            openUrl("https://github.com/termux/termux-app/releases")
        }
        findViewById<View>(R.id.btnModeCopyCmd).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("termux-setup", TermuxBootstrap.NON_ROOT_SETUP_CMD))
            Toast.makeText(this, "已复制命令，请到 Termux 粘贴执行", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnModeOpenTermux).setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage(TermuxNonRootTransport.TERMUX_PKG)
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "未安装 Termux", Toast.LENGTH_SHORT).show()
            }
        }
        cbModeTermuxCmdDone.setOnCheckedChangeListener { _, checked ->
            nonRootCmdConfirmed = checked
            lastModeProbe?.let { renderModeSelectionUi(it) }
        }
        btnStepModeConfirm.setOnClickListener { confirmAndAuthorizeSelectedMode() }

        // Step 2 (Preflight)
        findViewById<View>(R.id.btnSwitchMode).setOnClickListener {
            runPassiveModeProbe(initialSelection = false)
            goToStep(STEP_MODE)
        }
        findViewById<View>(R.id.btnDownloadFdroid).setOnClickListener {
            openUrl("https://f-droid.org/packages/com.termux/")
        }
        findViewById<View>(R.id.btnDownloadGithub).setOnClickListener {
            openUrl("https://github.com/termux/termux-app/releases")
        }
        btnGrantRunCmd.setOnClickListener {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(TermuxNonRootTransport.PERM_RUN_COMMAND),
                REQ_TERMUX_PERM
            )
        }
        findViewById<View>(R.id.btnCopySetupCmd).setOnClickListener {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("termux-setup", TermuxBootstrap.NON_ROOT_SETUP_CMD))
            Toast.makeText(this, "已复制命令，请到 Termux 粘贴执行", Toast.LENGTH_SHORT).show()
        }
        findViewById<View>(R.id.btnOpenTermux).setOnClickListener {
            val launch = packageManager.getLaunchIntentForPackage(TermuxNonRootTransport.TERMUX_PKG)
            if (launch != null) {
                startActivity(launch)
            } else {
                Toast.makeText(this, "未安装 Termux", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<View>(R.id.btnRecheck).setOnClickListener {
            RootShell.resetModeCache()
            runPreflightCheck(autoBootstrapIfMissing = false)
        }
        btnBootstrapScripts.setOnClickListener {
            runPreflightCheck(autoBootstrapIfMissing = true)
        }
        rgExistingPolicy.setOnCheckedChangeListener { _, _ -> updateStep1Cta() }
        btnStep1Next.setOnClickListener {
            prepareStep2Ui()
            goToStep(STEP_IMAGE)
        }

        // Step 2
        rgImageSource.setOnCheckedChangeListener { _, checkedId ->
            val local = checkedId == R.id.rbImageLocal
            llOnlineOptions.visibility = if (local) View.GONE else View.VISIBLE
            llLocalOptions.visibility = if (local) View.VISIBLE else View.GONE
        }
        findViewById<View>(R.id.btnPickImageFile).setOnClickListener {
            runCatching { pickLocalImageLauncher.launch(arrayOf("*/*")) }
                .onFailure { Toast.makeText(this, "无法打开文件选择器：${it.message}", Toast.LENGTH_SHORT).show() }
        }
        findViewById<View>(R.id.rowAdvParamsHeader).setOnClickListener { toggleAdvParams() }
        findViewById<View>(R.id.rowWizMem).setOnClickListener {
            val choices = listOf(1024, 1536, 1792, 2048, 2560, 3072)
            val labels = choices.map { "$it MB" }.toTypedArray()
            val idx = choices.indexOf(selectedMemMb).coerceAtLeast(0)
            alertDialogBuilder()
                .setTitle("虚拟机内存（MB）")
                .setSingleChoiceItems(labels, idx) { dlg, which ->
                    selectedMemMb = choices[which]
                    updateStep2ParamsDisplay()
                    dlg.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        rowWizSwap.setOnClickListener {
            val choices = listOf(0, 1024, 2048, 3072)
            val labels = choices.map { if (it == 0) "0 MB（关闭）" else "$it MB" }.toTypedArray()
            val idx = choices.indexOf(selectedSwapMb).coerceAtLeast(0)
            alertDialogBuilder()
                .setTitle("Swap 大小（MB）")
                .setSingleChoiceItems(labels, idx) { dlg, which ->
                    selectedSwapMb = choices[which]
                    updateStep2ParamsDisplay()
                    dlg.dismiss()
                }
                .setNegativeButton("取消", null)
                .show()
        }
        findViewById<View>(R.id.btnStep2Back).setOnClickListener { goToStep(STEP_PREFLIGHT) }
        findViewById<View>(R.id.btnStep2Start).setOnClickListener { startDeployment(resume = false) }

        // Step 4 (Deploy)
        findViewById<View>(R.id.rowInstallLogHeader).setOnClickListener { toggleInstallLog() }
        btnInstallCancel.setOnClickListener { confirmCancelInstall() }
        btnStep3Back.setOnClickListener { goToStep(STEP_IMAGE) }
        btnInstallResume.setOnClickListener { startDeployment(resume = true) }
        btnStep3Next.setOnClickListener {
            val policy = selectedExistingPolicy()
            if (policy == "scripts_only" || !swAutoBoot.isChecked) {
                enterMainApp(tab = 0)
            } else {
                enterStep4AndBoot()
            }
        }

        // Step 4
        btnBootStart.setOnClickListener { triggerBootStart() }
        btnOpenHa.setOnClickListener { openHaWebUi() }
        findViewById<View>(R.id.btnViewSerialLogs).setOnClickListener { enterMainApp(tab = 2) }
        btnEnterMain.setOnClickListener { enterMainApp(tab = 0) }
    }

    // ---------------- Navigation & Stepper ----------------

    private fun goToStep(step: Int) {
        currentStep = step.coerceIn(STEP_MODE, STEP_BOOT)
        stepContainers.forEachIndexed { idx, v ->
            v.visibility = if (idx + 1 == currentStep) View.VISIBLE else View.GONE
        }
        if (currentStep == STEP_DEPLOY) {
            stopBootPolling()
            startInstallPolling()
        } else if (currentStep == STEP_BOOT) {
            stopInstallPolling()
            startBootPolling()
            renderBootStage(lastStatus ?: StatusStore.latest().status)
        } else {
            stopInstallPolling()
            stopBootPolling()
        }
        updateStepChrome()
    }

    private fun updateStepChrome() {
        pbWizardStep.trackColor = themeColor(R.color.progress_track)
        pbWizardStep.setIndicatorColor(themeColor(R.color.primary))
        pbWizardStep.setProgressCompat(currentStep * 20, true)
        stepLabels.forEachIndexed { idx, tv ->
            val stepNum = idx + 1
            when {
                stepNum < currentStep -> {
                    tv.setTextColor(themeColor(R.color.ok))
                    TypographyApplier.setWeight(tv, 500)
                }
                stepNum == currentStep -> {
                    tv.setTextColor(themeColor(R.color.primary))
                    TypographyApplier.setWeight(tv, 600)
                }
                else -> {
                    tv.setTextColor(themeColor(R.color.text_secondary))
                    TypographyApplier.setWeight(tv, 400)
                }
            }
        }
    }

    private fun handleBackNavigation() {
        when (currentStep) {
            STEP_PREFLIGHT -> {
                runPassiveModeProbe(initialSelection = false)
                goToStep(STEP_MODE)
            }
            STEP_IMAGE -> goToStep(STEP_PREFLIGHT)
            STEP_DEPLOY -> {
                if (lastInstallStatus?.state == "running") {
                    Toast.makeText(this, "部署正在后台运行，可随时返回本页继续查看", Toast.LENGTH_SHORT).show()
                }
                finish()
            }
            else -> finish()
        }
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBackNavigation()
    }

    // ---------------- Step 1: Launch Mode Selection & Strict Auth ----------------

    /** Runs purely passive detection (never spawns `su` or sends `RUN_COMMAND`). */
    private fun runPassiveModeProbe(initialSelection: Boolean) {
        val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "unknown"
        tvModeDeviceInfo.text = "当前设备：$abi · Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）"

        val nr = RootShell.nonRoot()
        val probe = SetupWizardLogic.ModeProbe(
            suBinaryDetected = RootShell.hasSuBinary(),
            rootVerified = RootShell.isRootVerified(),
            termuxInstalled = nr?.isTermuxInstalled() == true,
            hasRunCommandPerm = nr?.hasRunCommandPermission() == true
        )
        lastModeProbe = probe

        if (initialSelection) {
            val prev = RootShell.preferredMode()
            selectedLaunchMode = SetupWizardLogic.recommendLaunchMode(probe, prev)
            // Only pre-check step 1 if user was ALREADY successfully using Non-Root and not recovering from an external-apps failure
            val brokenExternalApps = brokenReasonText?.contains("allow-external-apps") == true ||
                brokenReasonText?.contains("外部调用") == true ||
                brokenReasonText?.contains("拒绝") == true
            nonRootCmdConfirmed = (prev == TransportMode.TERMUX_NON_ROOT && probe.hasRunCommandPerm && !brokenExternalApps)
            cbModeTermuxCmdDone.isChecked = nonRootCmdConfirmed
        }
        renderModeSelectionUi(probe)
    }

    private fun selectLaunchMode(mode: TransportMode) {
        selectedLaunchMode = mode
        llModeAuthStatus.visibility = View.GONE
        lastModeProbe?.let { renderModeSelectionUi(it) }
    }

    private fun renderModeSelectionUi(probe: SetupWizardLogic.ModeProbe) {
        val rootSelected = selectedLaunchMode == TransportMode.ROOT
        rbModeRoot.isChecked = rootSelected
        rbModeNonRoot.isChecked = !rootSelected

        // Mandatory Termux Prerequisite Card (applies to BOTH Root & Non-Root!)
        if (probe.termuxInstalled) {
            tvTermuxPrereqBadge.text = "已安装"
            tvTermuxPrereqBadge.background = themeDrawable(R.drawable.bg_pill_ok)
            tvTermuxPrereqBadge.setTextColor(themeColor(R.color.ok))
            tvTermuxPrereqDesc.text =
                "无论选择 Root 模式还是非 Root 模式，本应用均依赖 Termux 提供 QEMU、UEFI 固件与后台运行环境。已检测到 Termux；若刚安装尚未打开过，请先打开一次完成初始化。"
            llTermuxPrereqDownload.visibility = View.GONE
            btnPrereqOpenTermux.visibility = View.VISIBLE
        } else {
            tvTermuxPrereqBadge.text = "未安装 · 必需"
            tvTermuxPrereqBadge.background = themeDrawable(R.drawable.bg_pill_bad)
            tvTermuxPrereqBadge.setTextColor(themeColor(R.color.warn))
            tvTermuxPrereqDesc.text =
                "无论选择 Root 模式还是非 Root 模式，本应用都必须依赖 Termux 才能运行 QEMU / HAOS。请先从 F-Droid 或 GitHub Releases 安装 Termux（不要用已停更的 Google Play 版），安装后打开一次再点「重新检测」。"
            llTermuxPrereqDownload.visibility = View.VISIBLE
            btnPrereqOpenTermux.visibility = View.GONE
        }

        // Root card availability badge & passive detail
        when {
            !probe.termuxInstalled -> {
                tvRootAvailBadge.text = "需先装 Termux"
                tvRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_caution)
                tvRootAvailBadge.setTextColor(themeColor(R.color.caution))
                tvRootDetectDetail.text = if (probe.suBinaryDetected || probe.rootVerified) {
                    "自检状态：检测到系统 su，但缺少必需的 Termux 运行环境；请先完成上方 Termux 安装。"
                } else {
                    "自检状态：未检测到 su 且未安装 Termux。"
                }
            }
            probe.rootVerified -> {
                tvRootAvailBadge.text = "已授权 · 推荐"
                tvRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvRootAvailBadge.setTextColor(themeColor(R.color.ok))
                tvRootDetectDetail.text = "自检状态：Termux 已就绪且已获得 Root 权限，无需再次弹窗，点击下方按钮即可继续。"
            }
            probe.suBinaryDetected -> {
                tvRootAvailBadge.text = "可用 · 推荐"
                tvRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvRootAvailBadge.setTextColor(themeColor(R.color.primary))
                tvRootDetectDetail.text = "自检状态：检测到系统 su 且 Termux 已安装；确认后将请求一次 Root 授权并校验 Termux 初始化状态。"
            }
            else -> {
                tvRootAvailBadge.text = "未检测到 su"
                tvRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_idle)
                tvRootAvailBadge.setTextColor(themeColor(R.color.text_secondary))
                tvRootDetectDetail.text = "自检状态：未发现 su 文件（可能未 Root；如使用 KernelSU / APatch 请先在管理器中对本应用放行后再点「重新检测」）。"
            }
        }

        // Non-Root card availability badge & passive detail
        when {
            !probe.termuxInstalled -> {
                tvNonRootAvailBadge.text = "需先装 Termux"
                tvNonRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_caution)
                tvNonRootAvailBadge.setTextColor(themeColor(R.color.caution))
                tvNonRootDetectDetail.text = "自检状态：未检测到 Termux，请先在上方「必需前置环境」完成安装并打开一次。"
            }
            probe.hasRunCommandPerm -> {
                tvNonRootAvailBadge.text = "已授权 · 可用"
                tvNonRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvNonRootAvailBadge.setTextColor(themeColor(R.color.ok))
                tvNonRootDetectDetail.text = "自检状态：已安装 Termux 且已授予 RUN_COMMAND 权限；确认 Termux 已开启外部调用后即可校验通信。"
            }
            else -> {
                tvNonRootAvailBadge.text = "可用（需配置）"
                tvNonRootAvailBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvNonRootAvailBadge.setTextColor(themeColor(R.color.primary))
                tvNonRootDetectDetail.text = "自检状态：已安装 Termux；请按下方顺序先在 Termux 开启外部调用，再弹窗授予 RUN_COMMAND 权限。"
            }
        }

        // Contextual cards when Non-Root mode is selected
        cardModeTermuxMissing.visibility = View.GONE
        if (!rootSelected) {
            cardModeShizuku.visibility = View.VISIBLE
            renderModeShizukuCard()
            cardModeNonRootGuide.visibility = if (probe.termuxInstalled) View.VISIBLE else View.GONE
            if (probe.termuxInstalled) {
                tvModeNonRootChecklist.text = when {
                    !nonRootCmdConfirmed ->
                        "请先完成第 1 步（在 Termux 粘贴执行命令）并勾选上方确认，再点下方按钮弹出授权框并校验通信。"
                    !probe.hasRunCommandPerm ->
                        "第 1 步已确认。点击下方按钮将弹出系统 RUN_COMMAND 授权框，允许后立即自动校验 Termux 通信。"
                    else ->
                        "第 1 步已确认且已授予 RUN_COMMAND 权限。点击下方按钮立即校验 Termux 通信是否畅通。"
                }
            }
        } else {
            cardModeShizuku.visibility = View.GONE
            cardModeNonRootGuide.visibility = View.GONE
        }

        updateModeConfirmCta()
    }

    private fun renderModeShizukuCard() {
        val st = ShizukuHelper.probeState(this)
        when (st) {
            ShizukuHelper.State.UNSUPPORTED_OS -> {
                tvModeShizukuBadge.text = "仅限 Android 11+"
                tvModeShizukuBadge.background = themeDrawable(R.drawable.bg_pill_idle)
                tvModeShizukuBadge.setTextColor(themeColor(R.color.text_secondary))
                tvModeShizukuDesc.text =
                    "当前为 Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}），系统不支持免电脑原生无线调试配对，已关闭此可选项。标准非 Root 模式不受影响。"
                btnModeShizukuAction.isEnabled = false
                btnModeShizukuAction.alpha = 0.45f
                btnModeShizukuAction.text = "当前系统不支持（需 Android 11+）"
            }
            ShizukuHelper.State.NOT_INSTALLED -> {
                tvModeShizukuBadge.text = "可选 · 未安装"
                tvModeShizukuBadge.background = themeDrawable(R.drawable.bg_pill_idle)
                tvModeShizukuBadge.setTextColor(themeColor(R.color.text_secondary))
                tvModeShizukuDesc.text =
                    "可选增强（兼容 Shizuku / Shizuku-Next / Shizuku+）：利用 Android 11+ 原生无线调试，可一键自动授予 RUN_COMMAND 与通知权限、同时将本应用与 Termux 加入省电白名单并设为 active 档位，以及 Android 12+ 一键解除幽灵进程限制。不装也可正常使用。"
                btnModeShizukuAction.isEnabled = !shizukuRunningAction
                btnModeShizukuAction.alpha = 1f
                btnModeShizukuAction.text = "获取 Shizuku（可选）"
            }
            ShizukuHelper.State.NOT_RUNNING -> {
                tvModeShizukuBadge.text = "已安装 · 未启动"
                tvModeShizukuBadge.background = themeDrawable(R.drawable.bg_pill_caution)
                tvModeShizukuBadge.setTextColor(themeColor(R.color.caution))
                tvModeShizukuDesc.text =
                    "检测到已安装 Shizuku，但服务尚未启动。请打开 Shizuku 通过「无线调试」启动后，返回点「重新检测」即可一键完成双白名单保活、自动授权与解除幽灵进程限制。"
                btnModeShizukuAction.isEnabled = !shizukuRunningAction
                btnModeShizukuAction.alpha = 1f
                btnModeShizukuAction.text = "打开 Shizuku 启动服务"
            }
            ShizukuHelper.State.NEED_PERMISSION -> {
                tvModeShizukuBadge.text = "可用 · 待授权"
                tvModeShizukuBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvModeShizukuBadge.setTextColor(themeColor(R.color.primary))
                tvModeShizukuDesc.text =
                    "Shizuku 服务正在运行。点击下方授权后将一键执行：① 自动授予 RUN_COMMAND 与通知权限；② 将本应用与 Termux 同时加入省电白名单并设为 active 活跃档位；③ Android 12+ 自动解除幽灵进程限制。"
                btnModeShizukuAction.isEnabled = !shizukuRunningAction
                btnModeShizukuAction.alpha = if (shizukuRunningAction) 0.55f else 1f
                btnModeShizukuAction.text = if (shizukuRunningAction) "正在执行 Shizuku 优化…" else "授权 Shizuku 并一键优化"
            }
            ShizukuHelper.State.READY -> {
                tvModeShizukuBadge.text = "已就绪"
                tvModeShizukuBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvModeShizukuBadge.setTextColor(themeColor(R.color.ok))
                tvModeShizukuDesc.text =
                    "Shizuku 已授权就绪！点击下方按钮即可一键自动授予 RUN_COMMAND / 通知权限、配置本应用 + Termux 双省电白名单与活跃保活，并在 Android 12+ 上解除幽灵进程限制。"
                btnModeShizukuAction.isEnabled = !shizukuRunningAction
                btnModeShizukuAction.alpha = if (shizukuRunningAction) 0.55f else 1f
                btnModeShizukuAction.text = if (shizukuRunningAction) "正在执行 Shizuku 优化…" else "一键执行权限授予与保活优化"
            }
        }
    }

    private fun handleShizukuActionClick() {
        if (shizukuRunningAction) return
        when (ShizukuHelper.probeState(this)) {
            ShizukuHelper.State.UNSUPPORTED_OS -> Unit
            ShizukuHelper.State.NOT_INSTALLED -> openUrl(ShizukuHelper.SHIZUKU_DOWNLOAD_URL)
            ShizukuHelper.State.NOT_RUNNING -> {
                val launch = packageManager.getLaunchIntentForPackage(ShizukuHelper.SHIZUKU_PKG)
                if (launch != null) {
                    startActivity(launch)
                } else {
                    openUrl(ShizukuHelper.SHIZUKU_DOWNLOAD_URL)
                }
            }
            ShizukuHelper.State.NEED_PERMISSION -> {
                shizukuRunningAction = true
                renderModeShizukuCard()
                if (!ShizukuHelper.requestPermission(REQ_SHIZUKU_PERM)) {
                    shizukuRunningAction = false
                    tvModeShizukuResult.visibility = View.VISIBLE
                    tvModeShizukuResult.text = "无法拉起 Shizuku 授权弹窗，请确认 Shizuku 服务正常运行。"
                    renderModeShizukuCard()
                }
            }
            ShizukuHelper.State.READY -> executeShizukuOptimizations()
        }
    }

    private fun executeShizukuOptimizations() {
        shizukuRunningAction = true
        renderModeShizukuCard()
        tvModeShizukuResult.visibility = View.VISIBLE
        tvModeShizukuResult.text = "正在通过 Shizuku 执行自动授权与保活加固…"
        val appCtx = applicationContext
        Actions.compute({
            ShizukuHelper.runAllNonRootOptimizations(appCtx)
        }) { res ->
            if (isFinishing || isDestroyed) return@compute
            shizukuRunningAction = false
            tvModeShizukuResult.visibility = View.VISIBLE
            tvModeShizukuResult.text = res.text().ifBlank { if (res.ok) "Shizuku 优化已完成" else "执行失败 rc=${res.code}" }
            runPassiveModeProbe(initialSelection = false)
        }
    }

    private fun openTermuxApp() {
        val launch = packageManager.getLaunchIntentForPackage(TermuxNonRootTransport.TERMUX_PKG)
        if (launch != null) {
            startActivity(launch)
        } else {
            Toast.makeText(this, "未安装 Termux", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateModeConfirmCta() {
        val probe = lastModeProbe
        if (modeAuthorizing) {
            btnStepModeConfirm.isEnabled = false
            btnStepModeConfirm.alpha = 0.55f
            btnStepModeConfirm.text = "正在等待权限确认…"
            return
        }
        if (probe?.termuxInstalled != true) {
            btnStepModeConfirm.isEnabled = false
            btnStepModeConfirm.alpha = 0.45f
            btnStepModeConfirm.text = "请先安装 Termux 后重新检测"
            return
        }
        if (selectedLaunchMode == TransportMode.ROOT) {
            btnStepModeConfirm.isEnabled = true
            btnStepModeConfirm.text = when {
                probe.rootVerified -> "使用 Root 模式并继续体检"
                probe.suBinaryDetected -> "请求 Root 授权并继续"
                else -> "尝试验证 Root 授权并继续"
            }
        } else {
            if (!nonRootCmdConfirmed) {
                btnStepModeConfirm.isEnabled = false
                btnStepModeConfirm.text = "请先完成第 1 步并在上方勾选确认"
            } else if (!probe.hasRunCommandPerm) {
                btnStepModeConfirm.isEnabled = true
                btnStepModeConfirm.text = "第 2 步：弹窗授权并校验通信"
            } else {
                btnStepModeConfirm.isEnabled = true
                btnStepModeConfirm.text = "校验 Termux 通信并继续"
            }
        }
        btnStepModeConfirm.alpha = if (btnStepModeConfirm.isEnabled) 1f else 0.45f
    }

    private fun showModeAuthStatus(loading: Boolean, isError: Boolean, message: String) {
        llModeAuthStatus.visibility = View.VISIBLE
        pbModeAuth.visibility = if (loading) View.VISIBLE else View.GONE
        tvModeAuthMsg.text = message
        tvModeAuthMsg.setTextColor(
            themeColor(
                when {
                    isError -> R.color.warn
                    loading -> R.color.primary
                    else -> R.color.ok
                }
            )
        )
    }

    private fun confirmAndAuthorizeSelectedMode() {
        if (modeAuthorizing) return
        val nr = RootShell.nonRoot()
        if (nr == null || !nr.isTermuxInstalled()) {
            showModeAuthStatus(
                loading = false,
                isError = true,
                message = "未检测到 Termux。无论 Root 模式还是非 Root 模式都必需先安装并打开一次 Termux。"
            )
            return
        }
        if (selectedLaunchMode == TransportMode.ROOT) {
            verifyAndCommitRootMode()
        } else {
            if (!nonRootCmdConfirmed) {
                showModeAuthStatus(
                    loading = false,
                    isError = true,
                    message = "请先复制上方命令并在 Termux 中粘贴执行，完成后勾选确认框再进行弹窗授权与通信校验。"
                )
                return
            }
            if (!nr.hasRunCommandPermission()) {
                // Request ONLY RUN_COMMAND once and wait for onRequestPermissionsResult — never touch su!
                modeAuthorizing = true
                pendingContinueAfterTermuxPerm = true
                updateModeConfirmCta()
                showModeAuthStatus(
                    loading = true,
                    isError = false,
                    message = "正在等待系统弹窗授予 Termux RUN_COMMAND 权限…"
                )
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(TermuxNonRootTransport.PERM_RUN_COMMAND),
                    REQ_TERMUX_PERM
                )
            } else {
                verifyAndCommitNonRootMode()
            }
        }
    }

    private fun verifyAndCommitRootMode() {
        modeAuthorizing = true
        updateModeConfirmCta()
        showModeAuthStatus(
            loading = true,
            isError = false,
            message = "正在请求 / 验证 Root 权限并检查 Termux 初始化状态（最多等待 30 秒）…"
        )
        Actions.compute({
            val granted = RootShell.verifyRoot(timeoutSec = 30, force = !RootShell.isRootVerified())
            if (!granted) return@compute Pair(false, false)
            val termuxReady = RootShell.raw("[ -x /data/data/com.termux/files/usr/bin/bash ]", timeoutSec = 6).ok
            Pair(true, termuxReady)
        }) { (granted, termuxReady) ->
            if (isFinishing || isDestroyed) return@compute
            modeAuthorizing = false
            if (!granted) {
                runPassiveModeProbe(initialSelection = false)
                showModeAuthStatus(
                    loading = false,
                    isError = true,
                    message = "未获得 Root 授权（拒绝、超时或设备未 Root）。请确认已在 Magisk / KernelSU 中允许本应用后重试，或改选「非 Root 模式」。"
                )
                updateModeConfirmCta()
            } else if (!termuxReady) {
                runPassiveModeProbe(initialSelection = false)
                showModeAuthStatus(
                    loading = false,
                    isError = true,
                    message = "已获得 Root 授权，但检测到 Termux 尚未完成首次初始化（缺少 usr/bin/bash）。请先点击上方「打开 Termux」等待其初始化完成，再点击下方按钮继续。"
                )
                updateModeConfirmCta()
            } else {
                RootShell.setPreferredMode(TransportMode.ROOT)
                CapabilityStore.invalidate()
                brokenModeWire = null
                brokenReasonText = null
                cardAuthBroken.visibility = View.GONE
                llModeAuthStatus.visibility = View.GONE
                runPassiveModeProbe(initialSelection = false)
                goToStep(STEP_PREFLIGHT)
                runPreflightCheck(autoBootstrapIfMissing = false)
            }
        }
    }

    private fun verifyAndCommitNonRootMode() {
        val nr = RootShell.nonRoot()
        if (nr == null || !nr.isTermuxInstalled() || !nr.hasRunCommandPermission()) {
            modeAuthorizing = false
            runPassiveModeProbe(initialSelection = false)
            showModeAuthStatus(loading = false, isError = true, message = "Termux 未安装或尚未授予 RUN_COMMAND 权限。")
            return
        }
        modeAuthorizing = true
        updateModeConfirmCta()
        showModeAuthStatus(
            loading = true,
            isError = false,
            message = "正在通过 Termux RUN_COMMAND 验证外部调用通道（allow-external-apps）…"
        )
        Actions.compute({
            nr.pingExternalApps(timeoutSec = 12)
        }) { res ->
            if (isFinishing || isDestroyed) return@compute
            modeAuthorizing = false
            if (res.ok) {
                RootShell.setPreferredMode(TransportMode.TERMUX_NON_ROOT)
                CapabilityStore.invalidate()
                brokenModeWire = null
                brokenReasonText = null
                cardAuthBroken.visibility = View.GONE
                llModeAuthStatus.visibility = View.GONE
                runPassiveModeProbe(initialSelection = false)
                goToStep(STEP_PREFLIGHT)
                runPreflightCheck(autoBootstrapIfMissing = false)
            } else {
                runPassiveModeProbe(initialSelection = false)
                showModeAuthStatus(
                    loading = false,
                    isError = true,
                    message = "Termux 外部调用验证失败：${res.text().ifBlank { "rc=${res.code}" }}\n请先复制上方命令在 Termux 执行，再点「验证 Termux 通道并继续」。"
                )
                updateModeConfirmCta()
            }
        }
    }

    // ---------------- Step 2: Preflight ----------------

    private fun renderDeviceStaticInfo() {
        val abi = Build.SUPPORTED_ABIS?.firstOrNull() ?: "unknown"
        val nr = RootShell.nonRoot()
        val termuxInstalled = nr?.isTermuxInstalled() == true
        val hasPerm = nr?.hasRunCommandPermission() == true
        tvDeviceSummary.text = "架构：$abi · Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）"

        Actions.compute({
            RootShell.activeMode()
        }) { mode ->
            if (isFinishing || isDestroyed) return@compute
            when (mode) {
                TransportMode.ROOT -> {
                    tvModeBadge.text = "Root 模式"
                    tvModeBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                    tvModeBadge.setTextColor(themeColor(R.color.ok))
                    cardTermuxMissing.visibility = View.GONE
                    cardNonRootSetup.visibility = View.GONE
                }
                TransportMode.TERMUX_NON_ROOT -> {
                    tvModeBadge.text = "非 Root 模式"
                    tvModeBadge.background = themeDrawable(R.drawable.bg_pill_info)
                    tvModeBadge.setTextColor(themeColor(R.color.primary))
                    cardTermuxMissing.visibility = View.GONE
                    cardNonRootSetup.visibility = View.GONE
                }
                TransportMode.UNAVAILABLE -> {
                    if (!termuxInstalled && RootShell.preferredMode() == TransportMode.TERMUX_NON_ROOT) {
                        tvModeBadge.text = "缺少 Termux"
                        tvModeBadge.background = themeDrawable(R.drawable.bg_pill_bad)
                        tvModeBadge.setTextColor(themeColor(R.color.warn))
                        cardTermuxMissing.visibility = View.VISIBLE
                        cardNonRootSetup.visibility = View.GONE
                    } else {
                        tvModeBadge.text = "待授权"
                        tvModeBadge.background = themeDrawable(R.drawable.bg_pill_caution)
                        tvModeBadge.setTextColor(themeColor(R.color.caution))
                        cardTermuxMissing.visibility = View.GONE
                        val showNonRoot = RootShell.preferredMode() == TransportMode.TERMUX_NON_ROOT
                        cardNonRootSetup.visibility = if (showNonRoot) View.VISIBLE else View.GONE
                        btnGrantRunCmd.visibility = if (showNonRoot && !hasPerm) View.VISIBLE else View.GONE
                    }
                }
            }
        }
    }

    private fun runPreflightCheck(autoBootstrapIfMissing: Boolean) {
        pbPreflight.visibility = View.VISIBLE
        tvPreflightError.visibility = View.GONE
        btnBootstrapScripts.visibility = View.GONE
        btnStep1Next.isEnabled = false
        renderDeviceStaticInfo()

        val ctx = applicationContext
        Actions.compute({
            var bsErr: String? = null
            if (autoBootstrapIfMissing) {
                val bs = HaosCtl.bootstrapTermux(ctx)
                if (!bs.ok) {
                    bsErr = "部署控制脚本失败 rc=${bs.code}\n${bs.text()}"
                }
            }
            val mode = RootShell.activeMode()
            if (mode == TransportMode.UNAVAILABLE) {
                return@compute Triple(null as InstallPreflight?, null as CapabilitySet?, bsErr ?: "未检测到可用的 Root 或 Termux 通道，请先完成上方配置。")
            }
            var pfRaw = HaosCtl.installPreflightRaw()
            if (!pfRaw.ok && !autoBootstrapIfMissing && (pfRaw.code == 127 || pfRaw.err.contains("No such file") || pfRaw.err.contains("haosctl"))) {
                // Clean Termux without ~/haos/haosctl yet: auto-deploy S1 scripts once so preflight succeeds
                val bs = HaosCtl.bootstrapTermux(ctx)
                if (bs.ok) {
                    pfRaw = HaosCtl.installPreflightRaw()
                }
            }
            val pf = if (pfRaw.ok) InstallPreflight.parse(pfRaw.out) else null
            val cap = runCatching { HaosCtl.capabilities() }.getOrNull() ?: CapabilityStore.fallbackForMode(mode)
            val err = when {
                bsErr != null -> bsErr
                pf != null -> null
                else -> "环境体检失败 rc=${pfRaw.code}\n${pfRaw.text().take(500)}"
            }
            Triple(pf, cap, err)
        }) { (pf, cap, err) ->
            if (isFinishing || isDestroyed) return@compute
            pbPreflight.visibility = View.GONE
            capabilities = cap
            if (cap != null) renderCapabilitiesSummary(cap)

            if (err != null || pf == null) {
                preflight = null
                llPreflightChecks.removeAllViews()
                tvPreflightError.visibility = View.VISIBLE
                tvPreflightError.text = err ?: "无法解析体检结果"
                btnBootstrapScripts.visibility = if (RootShell.activeMode() != TransportMode.UNAVAILABLE) View.VISIBLE else View.GONE
                cardExistingPolicy.visibility = View.GONE
                btnStep1Next.isEnabled = false
                return@compute
            }

            preflight = pf
            if (pf.mode == TransportMode.TERMUX_NON_ROOT) {
                cardNonRootSetup.visibility = View.GONE
            }
            selectedMemMb = pf.recommendedMemMb
            selectedSwapMb = if (cap?.swap == false || pf.mode != TransportMode.ROOT) 0 else pf.recommendedSwapMb
            renderPreflight(pf)
            updateStep1Cta()

            // Also check if an install job is already running in background
            Actions.compute({ runCatching { HaosCtl.installStatus() }.getOrNull() }) { ist ->
                if (!isFinishing && !isDestroyed && ist?.state == "running" && currentStep == STEP_PREFLIGHT) {
                    Toast.makeText(this, "检测到后台正在执行部署任务，已自动接管进度", Toast.LENGTH_SHORT).show()
                    goToStep(STEP_DEPLOY)
                }
            }
        }
    }

    private fun renderCapabilitiesSummary(cap: CapabilitySet) {
        val items = listOf(
            "mDNS 广播" to cap.mdns,
            "开机自启" to cap.autostart,
            "Swap" to cap.swap,
            "OOM 保护" to cap.oomProtect,
            "一键解除子进程限制" to cap.phantomDisable
        )
        val enabled = items.filter { it.second }.joinToString(" · ") { it.first }
        val disabled = items.filter { !it.second }.joinToString(" · ") { it.first }
        val sb = StringBuilder()
        if (enabled.isNotEmpty()) sb.append("可用能力：").append(enabled)
        if (disabled.isNotEmpty()) {
            if (sb.isNotEmpty()) sb.append('\n')
            sb.append("非 Root 自动降级：").append(disabled)
        }
        tvCapsSummary.text = sb.toString()
        tvCapsSummary.visibility = if (sb.isNotEmpty()) View.VISIBLE else View.GONE
    }

    private fun renderPreflight(pf: InstallPreflight) {
        llPreflightChecks.removeAllViews()
        for (chk in pf.checks) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = themeDrawable(R.drawable.bg_metric_tile)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = chk.title
                setTextColor(themeColor(R.color.text_primary))
                TypographyApplier.styleText(this, weight = 600, baseSp = 13.5f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val (badgeText, badgeBg, badgeFg) = when (chk.status) {
                "pass" -> Triple("通过", R.drawable.bg_pill_ok, R.color.ok)
                "fail" -> Triple("阻断", R.drawable.bg_pill_bad, R.color.warn)
                else -> Triple("注意", R.drawable.bg_pill_caution, R.color.caution)
            }
            top.addView(TextView(this).apply {
                text = badgeText
                setTextColor(themeColor(badgeFg))
                background = themeDrawable(badgeBg)
                setPadding(dp(8), dp(2), dp(8), dp(2))
                TypographyApplier.styleText(this, weight = 600, baseSp = 11.5f)
            })
            row.addView(top)

            if (chk.detail.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = chk.detail
                    setTextColor(themeColor(R.color.text_secondary))
                    setPadding(0, dp(4), 0, 0)
                    TypographyApplier.styleText(this, weight = 400, baseSp = 12f)
                })
            }
            if (chk.fixHint.isNotBlank()) {
                row.addView(TextView(this).apply {
                    text = "建议：${chk.fixHint}"
                    setTextColor(themeColor(if (chk.status == "fail") R.color.warn else R.color.caution))
                    setPadding(0, dp(3), 0, 0)
                    TypographyApplier.styleText(this, weight = 400, baseSp = 11.5f)
                })
            }
            llPreflightChecks.addView(row)
        }

        if (pf.existingInstall) {
            cardExistingPolicy.visibility = View.VISIBLE
            tvExistingSummary.text =
                "检测到已有 haos.img（实际占用约 ${pf.existingImageMb} MB），向导绝不会静默覆盖，请选择处理策略："
        } else {
            cardExistingPolicy.visibility = View.GONE
        }
    }

    private fun selectedExistingPolicy(): String? {
        if (preflight?.existingInstall != true) return null
        return when (rgExistingPolicy.checkedRadioButtonId) {
            R.id.rbPolicyScriptsOnly -> "scripts_only"
            R.id.rbPolicyBackupReinstall -> "backup_reinstall"
            else -> "takeover"
        }
    }

    private fun updateStep1Cta() {
        val pf = preflight
        val policy = selectedExistingPolicy()
        val canProceed = pf != null && (pf.ready || policy == "scripts_only")
        btnStep1Next.isEnabled = canProceed
        btnStep1Next.text = when {
            pf == null -> "请先完成环境体检"
            policy == "scripts_only" -> "下一步：确认升级控制脚本"
            !pf.ready -> "请先解决阻断项后再继续"
            else -> "下一步：选择镜像与参数"
        }
    }

    // ---------------- Step 2: Image & Params ----------------

    private fun prepareStep2Ui() {
        val policy = selectedExistingPolicy()
        when (policy) {
            "takeover" -> {
                cardStep2PolicyNotice.visibility = View.VISIBLE
                tvStep2PolicyNotice.text = "已选择「接管现有环境」：将保留现有 haos.img，自动更新控制脚本、补齐依赖、校验配置并可启动 HAOS。"
                cardImageSource.visibility = View.GONE
                cardStep2Params.visibility = View.VISIBLE
            }
            "scripts_only" -> {
                cardStep2PolicyNotice.visibility = View.VISIBLE
                tvStep2PolicyNotice.text = "已选择「仅升级脚本」：仅同步新版 haosctl、haosctl_install.py 与桥接脚本，不修改镜像和运行配置。"
                cardImageSource.visibility = View.GONE
                cardStep2Params.visibility = View.GONE
            }
            "backup_reinstall" -> {
                cardStep2PolicyNotice.visibility = View.VISIBLE
                tvStep2PolicyNotice.text = "已选择「备份后重装」：旧 haos.img、efi_vars.img 与 app.config.json 将重命名备份为 .bak，再执行全新安装。"
                cardImageSource.visibility = View.VISIBLE
                cardStep2Params.visibility = View.VISIBLE
            }
            else -> {
                cardStep2PolicyNotice.visibility = View.GONE
                cardImageSource.visibility = View.VISIBLE
                cardStep2Params.visibility = View.VISIBLE
            }
        }
        updateStep2ParamsDisplay()
    }

    private fun updateStep2ParamsDisplay() {
        val swapSupported = (capabilities?.swap ?: (preflight?.mode == TransportMode.ROOT))
        if (!swapSupported) selectedSwapMb = 0
        tvWizMemValue.text = "$selectedMemMb MB"
        if (swapSupported) {
            rowWizSwap.alpha = 1f
            rowWizSwap.isEnabled = true
            rowWizSwap.isClickable = true
            tvWizSwapValue.text = if (selectedSwapMb == 0) "0 MB（关闭）" else "$selectedSwapMb MB"
        } else {
            rowWizSwap.alpha = 0.5f
            rowWizSwap.isEnabled = false
            rowWizSwap.isClickable = false
            tvWizSwapValue.text = "非 Root 已禁用"
        }
        val swapDesc = if (swapSupported) "Swap $selectedSwapMb MB" else "Swap 0 MB（非 Root 自动禁用）"
        tvRecommendedSummary.text = "当前参数：虚拟机内存 $selectedMemMb MB · $swapDesc"
    }

    private fun toggleAdvParams() {
        advParamsExpanded = !advParamsExpanded
        animateCollapseView(
            target = llAdvParamsBody,
            chevron = ivAdvParamsChevron,
            expanded = advParamsExpanded,
            previous = advParamsAnimator
        ) { advParamsAnimator = it }
    }

    // ---------------- Step 3: Deploy Execution & Live Progress ----------------

    private fun startDeployment(resume: Boolean) {
        val policy = selectedExistingPolicy()
        val needImage = policy == null || policy == "backup_reinstall"
        val isLocal = rgImageSource.checkedRadioButtonId == R.id.rbImageLocal

        val mirror = if (needImage && !isLocal) etMirror.text.toString().trim().ifBlank { null } else null
        val imageUrl = if (needImage && !isLocal) etImageUrl.text.toString().trim().ifBlank { null } else null
        val imageFile = if (needImage && isLocal) etImageFile.text.toString().trim().ifBlank { null } else null

        if (!resume && needImage && isLocal && imageFile == null) {
            Toast.makeText(this, "请填写或选择本地 HAOS 镜像文件路径", Toast.LENGTH_SHORT).show()
            return
        }

        val memMb = if (policy == "scripts_only") null else selectedMemMb
        val swapMb = if (policy == "scripts_only") null else selectedSwapMb

        if (!resume) {
            installLogOffset = -1L
            installLogBuf.setLength(0)
            tvInstallLog.text = "正在部署控制脚本并启动后台安装任务…"
            lastBytesDone = 0L
            lastBytesAtMs = 0L
            currentSpeedBps = 0L
        }

        tvDeployError.visibility = View.GONE
        tvDeployTitle.text = if (resume) "正在断点续跑部署…" else "正在同步控制脚本…"
        tvDeployMsg.text = "S1 同步内置 Termux 控制脚本并校验 SHA-256…"
        pbDeployOverall.setProgressCompat(5, true)
        goToStep(STEP_DEPLOY)

        HaosService.start(this, false)
        HaosService.updateInstallProgress(this, "正在部署 HAOS 环境…")

        val appCtx = applicationContext
        Actions.compute({
            try {
                val bs = HaosCtl.bootstrapTermux(appCtx)
                if (!bs.ok) {
                    return@compute RootShell.Result(bs.code, bs.out, "S1 部署控制脚本失败：${bs.text()}")
                }
                HaosCtl.installStart(
                    mirror = mirror,
                    imageUrl = imageUrl,
                    imageFile = imageFile,
                    memMb = memMb,
                    swapMb = swapMb,
                    existingPolicy = policy,
                    resume = resume,
                    noBoot = true
                )
            } catch (e: Exception) {
                RootShell.Result(-1, "", "参数或执行异常：${e.message}")
            }
        }) { res ->
            if (isFinishing || isDestroyed) return@compute
            if (!res.ok) {
                HaosService.updateInstallProgress(this, null)
                tvDeployTitle.text = "启动部署失败"
                tvDeployStateBadge.text = "失败"
                tvDeployStateBadge.background = themeDrawable(R.drawable.bg_pill_bad)
                tvDeployStateBadge.setTextColor(themeColor(R.color.warn))
                tvDeployError.visibility = View.VISIBLE
                tvDeployError.text = "启动失败 rc=${res.code}\n${res.text()}"
                btnInstallCancel.visibility = View.GONE
                btnStep3Back.visibility = View.VISIBLE
                btnInstallResume.visibility = View.VISIBLE
                btnStep3Next.visibility = View.GONE
                stopInstallPolling()
                return@compute
            }
            startInstallPolling()
            fetchInstallTick()
        }
    }

    private fun startInstallPolling() {
        if (installPolling) return
        installPolling = true
        handler.removeCallbacks(pollInstallRunnable)
        handler.post(pollInstallRunnable)
    }

    private fun stopInstallPolling() {
        installPolling = false
        handler.removeCallbacks(pollInstallRunnable)
    }

    private fun fetchInstallTick() {
        val useOffset = installLogOffset
        Actions.compute({
            val st = runCatching { HaosCtl.installStatus() }.getOrNull()
            val logRes = runCatching { HaosCtl.installLogs(useOffset, 200) }.getOrNull()
            val delta = if (logRes?.ok == true) LogDelta.parse(logRes.out) else null
            Pair(st, delta)
        }) { (st, delta) ->
            if (isFinishing || isDestroyed) return@compute
            if (st != null) {
                lastInstallStatus = st
                renderInstallStatus(st)
            }
            if (delta != null) {
                applyInstallLogDelta(delta, useOffset)
            }
        }
    }

    private fun renderInstallStatus(st: InstallStatus) {
        val now = System.currentTimeMillis()
        if (st.bytesDone > lastBytesDone && lastBytesAtMs > 0L) {
            val dtMs = (now - lastBytesAtMs).coerceAtLeast(1L)
            currentSpeedBps = ((st.bytesDone - lastBytesDone) * 1000L) / dtMs
            lastBytesDone = st.bytesDone
            lastBytesAtMs = now
        } else if (st.bytesDone > 0L && lastBytesAtMs == 0L) {
            lastBytesDone = st.bytesDone
            lastBytesAtMs = now
        } else if (st.state != "running") {
            currentSpeedBps = 0L
        }

        val overall = SetupWizardLogic.overallDeployProgressPct(st.stages)
        pbDeployOverall.trackColor = themeColor(R.color.progress_track)
        pbDeployOverall.setProgressCompat(overall, true)

        val activeStage = st.stages.firstOrNull { it.id == st.currentStage }
        val activeTitle = if (st.currentStage.isNotBlank()) SetupWizardLogic.stageTitle(st.currentStage) else "部署进度"

        val bytesText = SetupWizardLogic.formatBytesProgress(st.bytesDone, st.bytesTotal, currentSpeedBps)
        if (bytesText.isNotEmpty()) {
            tvDownloadStats.visibility = View.VISIBLE
            tvDownloadStats.text = bytesText
        } else {
            tvDownloadStats.visibility = View.GONE
        }

        when (st.state) {
            "running" -> {
                tvDeployTitle.text = "$activeTitle（$overall%）"
                tvDeployMsg.text = activeStage?.message?.ifBlank { "后台执行中，切后台不会中断…" } ?: "后台执行中…"
                tvDeployStateBadge.text = "进行中"
                tvDeployStateBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvDeployStateBadge.setTextColor(themeColor(R.color.primary))
                pbDeployOverall.setIndicatorColor(themeColor(R.color.primary))
                tvDeployError.visibility = View.GONE

                btnInstallCancel.visibility = View.VISIBLE
                btnStep3Back.visibility = View.GONE
                btnInstallResume.visibility = View.GONE
                btnStep3Next.visibility = View.GONE

                val notifText = buildString {
                    append("部署中 · ").append(activeTitle).append(" (").append(overall).append("%)")
                    if (bytesText.isNotEmpty()) append(" · ").append(bytesText)
                }
                HaosService.updateInstallProgress(this, notifText)
            }
            "done" -> {
                stopInstallPolling()
                HaosService.updateInstallProgress(this, null)
                UiPrefs.setSetupWizardSkipped(this, false)
                tvDeployTitle.text = "部署全部完成（100%）"
                tvDeployMsg.text = "Termux 依赖、控制脚本、镜像与配置已准备就绪。"
                tvDeployStateBadge.text = "完成"
                tvDeployStateBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvDeployStateBadge.setTextColor(themeColor(R.color.ok))
                pbDeployOverall.setProgressCompat(100, true)
                pbDeployOverall.setIndicatorColor(themeColor(R.color.ok))
                tvDeployError.visibility = View.GONE

                btnInstallCancel.visibility = View.GONE
                btnStep3Back.visibility = View.GONE
                btnInstallResume.visibility = View.GONE
                btnStep3Next.visibility = View.VISIBLE
                val policy = selectedExistingPolicy()
                btnStep3Next.text = if (policy == "scripts_only" || !swAutoBoot.isChecked) {
                    "完成并进入主界面"
                } else {
                    "下一步：首次启动守望"
                }
            }
            "failed", "cancelled" -> {
                stopInstallPolling()
                HaosService.updateInstallProgress(this, null)
                val cancelled = st.state == "cancelled"
                tvDeployTitle.text = if (cancelled) "部署已取消" else "部署中断：$activeTitle"
                tvDeployMsg.text = if (cancelled) {
                    "已安全清理临时文件，已下载的原始压缩包与已有镜像均已保留。"
                } else {
                    "可修复网络或空间问题后点击「断点重试」，已完成的阶段会自动跳过。"
                }
                tvDeployStateBadge.text = if (cancelled) "已取消" else "失败"
                tvDeployStateBadge.background = themeDrawable(if (cancelled) R.drawable.bg_pill_caution else R.drawable.bg_pill_bad)
                tvDeployStateBadge.setTextColor(themeColor(if (cancelled) R.color.caution else R.color.warn))
                pbDeployOverall.setIndicatorColor(themeColor(if (cancelled) R.color.caution else R.color.warn))
                if (st.error.isNotBlank()) {
                    tvDeployError.visibility = View.VISIBLE
                    tvDeployError.text = st.error
                }

                btnInstallCancel.visibility = View.GONE
                btnStep3Back.visibility = View.VISIBLE
                btnInstallResume.visibility = View.VISIBLE
                btnStep3Next.visibility = View.GONE
            }
        }

        renderDeployStageRows(st.stages)
    }

    private fun renderDeployStageRows(stages: List<InstallStage>) {
        val byId = stages.associateBy { it.id }
        llDeployStages.removeAllViews()
        for (id in SetupWizardLogic.DEPLOY_STAGES) {
            val st = byId[id] ?: InstallStage(id, "pending", 0, "")
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = themeDrawable(R.drawable.bg_metric_tile)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = SetupWizardLogic.stageTitle(id)
                setTextColor(themeColor(R.color.text_primary))
                TypographyApplier.styleText(this, weight = 500, baseSp = 13f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val (bgRes, fgRes) = when (st.status) {
                "done" -> R.drawable.bg_pill_ok to R.color.ok
                "running" -> R.drawable.bg_pill_info to R.color.primary
                "warn", "cancelled" -> R.drawable.bg_pill_caution to R.color.caution
                "failed" -> R.drawable.bg_pill_bad to R.color.warn
                else -> R.drawable.bg_pill_idle to R.color.text_secondary
            }
            top.addView(TextView(this).apply {
                text = SetupWizardLogic.stageStatusLabel(st.status, st.progressPct)
                background = themeDrawable(bgRes)
                setTextColor(themeColor(fgRes))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                TypographyApplier.styleText(this, weight = 600, baseSp = 11.5f)
            })
            card.addView(top)

            if (st.message.isNotBlank()) {
                card.addView(TextView(this).apply {
                    text = st.message
                    setTextColor(themeColor(R.color.text_secondary))
                    setPadding(0, dp(3), 0, 0)
                    TypographyApplier.styleText(this, weight = 400, baseSp = 11.5f)
                })
            }
            llDeployStages.addView(card)
        }
    }

    private fun applyInstallLogDelta(delta: LogDelta, requestedOffset: Long) {
        installLogOffset = delta.offset
        if (!delta.reset && requestedOffset >= 0 && delta.text.isEmpty()) return
        if (delta.reset || requestedOffset < 0) {
            installLogBuf.setLength(0)
            installLogBuf.append(delta.text)
        } else {
            installLogBuf.append(delta.text)
            if (installLogBuf.length > 80_000) {
                installLogBuf.delete(0, installLogBuf.length - 80_000)
            }
        }
        tvInstallLogSummary.text = if (installLogExpanded) "收起 · ${installLogBuf.length} 字符" else "展开 · ${installLogBuf.length} 字符"
        val snapshot = installLogBuf.toString().ifBlank { "等待输出…" }
        val gen = ++installHighlightGen
        val pal = logPalette
        Actions.compute({ LogHighlight.build(snapshot, pal) }) { cs ->
            if (isFinishing || isDestroyed || gen != installHighlightGen) return@compute
            tvInstallLog.text = cs
            if (installLogExpanded) {
                svInstallLog.post {
                    val contentH = tvInstallLog.height + svInstallLog.paddingTop + svInstallLog.paddingBottom
                    svInstallLog.scrollTo(0, (contentH - svInstallLog.height).coerceAtLeast(0))
                }
            }
        }
    }

    private fun toggleInstallLog() {
        installLogExpanded = !installLogExpanded
        tvInstallLogSummary.text = if (installLogExpanded) "收起 · ${installLogBuf.length} 字符" else "展开 · ${installLogBuf.length} 字符"
        animateCollapseView(
            target = frameInstallLog,
            chevron = ivInstallLogChevron,
            expanded = installLogExpanded,
            previous = installLogAnimator,
            fixedExpandedPx = dp(220)
        ) { installLogAnimator = it }
    }

    private fun confirmCancelInstall() {
        alertDialogBuilder()
            .setTitle("取消部署任务")
            .setMessage("将安全停止后台安装任务并清理临时文件（不会删除已下载的原始压缩包或已有 haos.img）。确定取消？")
            .setNegativeButton("继续部署", null)
            .setPositiveButton("确定取消") { _, _ ->
                btnInstallCancel.isEnabled = false
                Actions.compute({ HaosCtl.installCancel() }) {
                    if (isFinishing || isDestroyed) return@compute
                    btnInstallCancel.isEnabled = true
                    HaosService.updateInstallProgress(this, null)
                    fetchInstallTick()
                }
            }
            .show()
    }

    // ---------------- Step 4: First Boot Watch ----------------

    private fun enterStep4AndBoot() {
        goToStep(STEP_BOOT)
        if (!bootStartedAutomatically) {
            bootStartedAutomatically = true
            val st = lastStatus ?: StatusStore.latest().status
            if (st?.qemuRunning != true) {
                triggerBootStart()
            }
        }
    }

    private fun triggerBootStart() {
        btnBootStart.isEnabled = false
        tvBootSummary.text = "正在执行 haosctl start 拉起 QEMU / HAOS…"
        val started = Actions.run("启动 HAOS", { HaosCtl.start() }) { r ->
            if (isFinishing || isDestroyed) return@run
            btnBootStart.isEnabled = true
            if (!r.ok) {
                tvBootSummary.text = "启动失败 rc=${r.code}：${r.text().take(300)}"
                btnBootStart.visibility = View.VISIBLE
            } else {
                tvBootSummary.text = "QEMU 已拉起，正在监听串口启动里程碑…"
                StatusStore.refresh()
            }
        }
        if (!started) {
            btnBootStart.isEnabled = true
            tvBootSummary.text = "有其他操作正在执行，请稍候重试"
        }
    }

    private fun startBootPolling() {
        handler.removeCallbacks(pollBootRunnable)
        handler.post(pollBootRunnable)
    }

    private fun stopBootPolling() {
        handler.removeCallbacks(pollBootRunnable)
    }

    override fun onStatus(s: StatusStore.Snapshot) {
        lastStatus = s.status
        if (currentStep == STEP_BOOT && !isFinishing && !isDestroyed) {
            renderBootStage(s.status)
        }
    }

    private fun renderBootStage(st: Status?) {
        val stage = st?.bootStage ?: "stopped"
        val running = st?.qemuRunning == true
        val http = st?.uiHttp ?: 0
        val idx = SetupWizardLogic.bootMilestoneIndex(stage, running, http)
        val isReady = idx >= 5

        when {
            isReady -> {
                tvBootTitle.text = "Home Assistant 已就绪"
                tvBootTitle.setTextColor(themeColor(R.color.ok))
                tvBootHttpBadge.text = if (http > 0) "HTTP $http" else "就绪"
                tvBootHttpBadge.background = themeDrawable(R.drawable.bg_pill_ok)
                tvBootHttpBadge.setTextColor(themeColor(R.color.ok))
                val ip = st?.lanIp?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
                val port = st?.uiPort?.takeIf { it in 1..65535 } ?: 8123
                tvBootSummary.text = "访问地址：http://$ip:$port/ · PID ${st?.qemuPid ?: 0}"
                btnOpenHa.visibility = View.VISIBLE
                btnBootStart.visibility = View.GONE
            }
            idx == -2 -> {
                tvBootTitle.text = "进入 Rescue 恢复模式"
                tvBootTitle.setTextColor(themeColor(R.color.warn))
                tvBootHttpBadge.text = "A_TRY ${st?.aTry ?: "?"}"
                tvBootHttpBadge.background = themeDrawable(R.drawable.bg_pill_bad)
                tvBootHttpBadge.setTextColor(themeColor(R.color.warn))
                tvBootSummary.text = "检测到 HAOS 进入 rescue 模式；可点击下方按钮重启以自动重置 A_TRY=0。"
                btnOpenHa.visibility = View.GONE
                btnBootStart.visibility = View.VISIBLE
                btnBootStart.text = "重启 HAOS（重置 A_TRY）"
                btnBootStart.setOnClickListener {
                    Actions.run("重启 HAOS", { HaosCtl.restart(force = true) }) {
                        StatusStore.refresh()
                    }
                }
            }
            idx == -1 -> {
                tvBootTitle.text = "HAOS 未运行"
                tvBootTitle.setTextColor(themeColor(R.color.text_secondary))
                tvBootHttpBadge.text = "已停止"
                tvBootHttpBadge.background = themeDrawable(R.drawable.bg_pill_idle)
                tvBootHttpBadge.setTextColor(themeColor(R.color.text_secondary))
                tvBootSummary.text = "点击下方按钮启动 HAOS，向导将持续跟踪首次启动里程碑。"
                btnOpenHa.visibility = View.GONE
                btnBootStart.visibility = View.VISIBLE
                btnBootStart.text = "启动 HAOS"
                btnBootStart.setOnClickListener { triggerBootStart() }
            }
            else -> {
                val curM = SetupWizardLogic.BOOT_MILESTONES.getOrNull(idx)
                tvBootTitle.text = curM?.title ?: "正在启动 HAOS"
                tvBootTitle.setTextColor(themeColor(R.color.primary))
                tvBootHttpBadge.text = "启动中"
                tvBootHttpBadge.background = themeDrawable(R.drawable.bg_pill_info)
                tvBootHttpBadge.setTextColor(themeColor(R.color.primary))
                val up = st?.let {
                    val sec = if (it.guestUptimeSec > 0) it.guestUptimeSec else it.elapsedSec
                    if (sec > 0) "已运行 ${StatusPhase.fmt(sec)}" else "刚启动"
                } ?: "同步中"
                tvBootSummary.text = "PID ${st?.qemuPid ?: 0} · $up · 启动轮次 ${st?.rounds ?: 0} · 重启 ${st?.reboots ?: 0} 次"
                btnOpenHa.visibility = View.GONE
                btnBootStart.visibility = View.GONE
            }
        }

        llBootMilestones.removeAllViews()
        SetupWizardLogic.BOOT_MILESTONES.forEachIndexed { i, m ->
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(9), dp(12), dp(9))
                background = themeDrawable(R.drawable.bg_metric_tile)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(TextView(this).apply {
                text = "${i + 1}. ${m.title}"
                setTextColor(themeColor(R.color.text_primary))
                TypographyApplier.styleText(this, weight = if (i == idx) 600 else 500, baseSp = 13f)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val (badge, bgRes, fgRes) = when {
                isReady || (idx > i && idx >= 0) -> Triple("已完成", R.drawable.bg_pill_ok, R.color.ok)
                idx == i -> Triple("进行中", R.drawable.bg_pill_info, R.color.primary)
                else -> Triple("等待中", R.drawable.bg_pill_idle, R.color.text_secondary)
            }
            top.addView(TextView(this).apply {
                text = badge
                background = themeDrawable(bgRes)
                setTextColor(themeColor(fgRes))
                setPadding(dp(8), dp(2), dp(8), dp(2))
                TypographyApplier.styleText(this, weight = 600, baseSp = 11.5f)
            })
            card.addView(top)

            card.addView(TextView(this).apply {
                text = m.detail
                setTextColor(themeColor(R.color.text_secondary))
                setPadding(0, dp(3), 0, 0)
                TypographyApplier.styleText(this, weight = 400, baseSp = 11.5f)
            })
            llBootMilestones.addView(card)
        }
    }

    private fun openHaWebUi() {
        val st = lastStatus ?: StatusStore.latest().status
        val ip = st?.lanIp?.takeIf { it.isNotBlank() } ?: "127.0.0.1"
        val port = st?.uiPort?.takeIf { it in 1..65535 } ?: 8123
        openUrl("http://$ip:$port/")
    }

    private fun enterMainApp(tab: Int) {
        val intent = Intent(this, MainActivity::class.java)
            .putExtra(MainActivity.EXTRA_TAB, tab)
            .putExtra(MainActivity.EXTRA_SKIP_PREFLIGHT, true)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        startActivity(intent)
        finish()
    }

    // ---------------- Shared UI Helpers ----------------

    private fun animateCollapseView(
        target: View,
        chevron: ImageView,
        expanded: Boolean,
        previous: ValueAnimator?,
        fixedExpandedPx: Int? = null,
        store: (ValueAnimator?) -> Unit
    ) {
        previous?.cancel()
        store(null)
        chevron.animate().cancel()
        chevron.animate()
            .rotation(if (expanded) 90f else 0f)
            .setDuration(220L)
            .setInterpolator(FastOutSlowInInterpolator())
            .start()

        val fullH = fixedExpandedPx ?: run {
            val w = (target.parent as? View)?.let { it.width - it.paddingStart - it.paddingEnd }
                ?.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels - dp(64))
            target.measure(
                View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            )
            target.measuredHeight.coerceAtLeast(1)
        }
        val startH = if (target.visibility == View.VISIBLE) target.height else 0
        val endH = if (expanded) fullH else 0

        if (expanded && target.visibility != View.VISIBLE) {
            target.layoutParams = target.layoutParams.apply { height = 0 }
            target.alpha = 0f
            target.visibility = View.VISIBLE
        }
        if (startH == endH) {
            if (!expanded) target.visibility = View.GONE
            target.alpha = 1f
            target.layoutParams = target.layoutParams.apply {
                height = fixedExpandedPx ?: ViewGroup.LayoutParams.WRAP_CONTENT
            }
            return
        }

        val anim = ValueAnimator.ofInt(startH, endH).apply {
            duration = 220L
            interpolator = FastOutSlowInInterpolator()
            var cancelled = false
            addUpdateListener { a ->
                val h = a.animatedValue as Int
                target.layoutParams = target.layoutParams.apply { height = h }
                target.alpha = (h.toFloat() / fullH.coerceAtLeast(1)).coerceIn(0f, 1f)
                target.requestLayout()
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    if (cancelled) return
                    if (!expanded) {
                        target.visibility = View.GONE
                    }
                    target.alpha = 1f
                    target.layoutParams = target.layoutParams.apply {
                        height = fixedExpandedPx ?: ViewGroup.LayoutParams.WRAP_CONTENT
                    }
                    target.requestLayout()
                }
            })
            start()
        }
        store(anim)
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (e: Exception) {
            Toast.makeText(this, "无法打开浏览器：${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val STEP_MODE = 1
        const val STEP_PREFLIGHT = 2
        const val STEP_IMAGE = 3
        const val STEP_DEPLOY = 4
        const val STEP_BOOT = 5

        const val EXTRA_FROM_SETTINGS = "from_settings"
        const val EXTRA_RESUME_RUNNING = "resume_running"
        const val EXTRA_START_STEP = "start_step"
        const val EXTRA_BROKEN_MODE = "broken_mode"
        const val EXTRA_BROKEN_REASON = "broken_reason"
        private const val REQ_TERMUX_PERM = 2001
        private const val REQ_SHIZUKU_PERM = 2002
        private const val INSTALL_POLL_MS = 1500L
        private const val BOOT_POLL_MS = 5000L
    }
}
