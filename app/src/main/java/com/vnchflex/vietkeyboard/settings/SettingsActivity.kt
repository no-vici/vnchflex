package com.vnchflex.vietkeyboard.settings

import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.vnchflex.vietkeyboard.R
import com.vnchflex.vietkeyboard.macro.Macro
import com.vnchflex.vietkeyboard.macro.MacroStore
import com.vnchflex.vietkeyboard.suggestion.PersonalDictionaryStore
import com.vnchflex.vietkeyboard.suggestion.PersonalWord
import org.json.JSONArray
import org.json.JSONObject

/**
 * Gboard-identical Settings Activity + vnchKey Free Diacritics & Macro Editor.
 *
 * Menu structure identical to Gboard:
 * 1. Ngôn ngữ & Kiểu gõ (Languages & vnchKey Free Diacritics: Telex Tự Do, VNI, Dấu trước âm SenFlex, Chánh tả)
 * 2. Tùy chọn (Preferences: Hàng phím số, Phím chuyển ngôn ngữ, Nhấn giữ lấy ký hiệu, Chiều cao, Một tay, Âm thanh, Rung, Phóng to phím, Độ trễ nhấn giữ)
 * 3. Giao diện (Theme: Gboard Light, Gboard Dark, Material You, Đường viền phím)
 * 4. Sửa văn bản (Text correction: Dải đề xuất, Đề xuất từ tiếp theo, Chặn từ phản cảm, Tự động sửa, Hoàn tác khi xóa lùi, Tự động viết hoa, Nhấn đúp dấu cách)
 * 5. Từ điển (Dictionary: Từ điển cá nhân - Personal dictionary, Thêm/Sửa/Xóa từ)
 * 6. Bảng gõ tắt / Macro (vnchKey Personal Shorthand & Macro Editor: Thêm/Sửa/Xóa, Khôi phục mặc định)
 * 7. Nhập bằng cử chỉ (Glide typing)
 * 8. Nhập bằng giọng nói & Bảng nhớ tạm (Voice typing & Clipboard)
 * 9. Nâng cao (Advanced: Xóa các từ đã học)
 * 10. Giới thiệu (About vnchFlex)
 */
class SettingsActivity : AppCompatActivity() {
    private enum class Screen {
        MAIN,
        LANGUAGES_VNCHKEY,
        PREFERENCES,
        THEME,
        TEXT_CORRECTION,
        DICTIONARY,
        PERSONAL_DICTIONARY,
        ENGLISH_WHITELIST,
        MACRO_EDITOR,
        GLIDE_TYPING,
        VOICE_CLIPBOARD,
        BACKUP_RESTORE,
        ADVANCED,
        ABOUT,
        NON_COMPOSING_APPS
    }

    private lateinit var prefs: KeyboardPreferences
    private lateinit var macroStore: MacroStore
    private lateinit var dictStore: PersonalDictionaryStore

    private lateinit var container: LinearLayout
    private lateinit var toolbarTitle: TextView
    private lateinit var btnBack: ImageView
    private var currentScreen = Screen.MAIN

    private var pendingExportJson: String? = null
    private val exportBackupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        val json = pendingExportJson
        pendingExportJson = null
        if (uri != null && json != null) writeBackupToUri(uri, json)
    }
    private val importBackupLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) readBackupFromUri(uri)
    }
    private val importCorpusFileLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                contentResolver.openInputStream(uri)?.use { it.bufferedReader(Charsets.UTF_8).readText() }.orEmpty()
            }.onSuccess { text ->
                processCorpusText(text)
            }.onFailure { e ->
                Toast.makeText(this, tr("Không đọc được file: ${e.message}", "Failed to read file: ${e.message}"), Toast.LENGTH_SHORT).show()
            }
        }
    }
    private val importOnnxModelLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                val modelsDir = java.io.File(filesDir, "models").apply { mkdirs() }
                val dest = java.io.File(modelsDir, "vi_corrector.onnx")
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                } ?: error(tr("Không mở được file", "Cannot open file"))
                dest
            }.onSuccess { dest ->
                val sizeMb = dest.length() / (1024f * 1024f)
                Toast.makeText(this, String.format(tr("Đã nạp model ONNX (%.2f MB)", "Loaded ONNX model (%.2f MB)"), sizeMb), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.ADVANCED)
            }.onFailure { e ->
                Toast.makeText(this, tr("Lỗi nạp model: ${e.message}", "Model load error: ${e.message}"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // v1.6 Material You: áp dụng Dynamic Color cho activity khi thiết bị hỗ trợ (Android 12+) + chủ đề material_you.
        if (KeyboardPreferences(this).themeMode == "material_you") {
            com.google.android.material.color.DynamicColors.applyToActivityIfAvailable(this)
        }
        setContentView(R.layout.activity_settings)
        findViewById<View>(android.R.id.content)?.let { root ->
            androidx.core.view.ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
                val bars = insets.getInsets(
                    androidx.core.view.WindowInsetsCompat.Type.systemBars() or
                        androidx.core.view.WindowInsetsCompat.Type.displayCutout()
                )
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                insets
            }
        }

        prefs = KeyboardPreferences(this)
        macroStore = MacroStore(this)
        dictStore = PersonalDictionaryStore(this)

        container = findViewById(R.id.settings_container)
        toolbarTitle = findViewById(R.id.tv_toolbar_title)
        btnBack = findViewById(R.id.btn_nav_back)

        btnBack.setOnClickListener { navigateTo(Screen.MAIN) }

        findViewById<Button>(R.id.btn_open_ime_settings).setOnClickListener {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }

        val initialSection = intent?.getStringExtra("section")
        when (initialSection) {
            "macro" -> navigateTo(Screen.MACRO_EDITOR)
            "dictionary" -> navigateTo(Screen.PERSONAL_DICTIONARY)
            "theme" -> navigateTo(Screen.THEME)
            else -> navigateTo(Screen.MAIN)
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (currentScreen == Screen.PERSONAL_DICTIONARY || currentScreen == Screen.ENGLISH_WHITELIST) {
            navigateTo(Screen.DICTIONARY)
        } else if (currentScreen == Screen.NON_COMPOSING_APPS) {
            navigateTo(Screen.LANGUAGES_VNCHKEY)
        } else if (currentScreen != Screen.MAIN) {
            navigateTo(Screen.MAIN)
        } else {
            super.onBackPressed()
        }
    }

    private fun navigateTo(screen: Screen) {
        currentScreen = screen
        container.removeAllViews()
        btnBack.visibility = if (screen == Screen.MAIN) View.GONE else View.VISIBLE

        when (screen) {
            Screen.MAIN -> renderMainScreen()
            Screen.LANGUAGES_VNCHKEY -> renderLanguagesVnchKeyScreen()
            Screen.PREFERENCES -> renderPreferencesScreen()
            Screen.THEME -> renderThemeScreen()
            Screen.TEXT_CORRECTION -> renderTextCorrectionScreen()
            Screen.DICTIONARY -> renderDictionaryScreen()
            Screen.PERSONAL_DICTIONARY -> renderPersonalDictionaryScreen()
            Screen.ENGLISH_WHITELIST -> renderEnglishWhitelistScreen()
            Screen.MACRO_EDITOR -> renderMacroEditorScreen()
            Screen.GLIDE_TYPING -> renderGlideTypingScreen()
            Screen.VOICE_CLIPBOARD -> renderVoiceClipboardScreen()
            Screen.BACKUP_RESTORE -> renderBackupRestoreScreen()
            Screen.ADVANCED -> renderAdvancedScreen()
            Screen.ABOUT -> renderAboutScreen()
            Screen.NON_COMPOSING_APPS -> renderNonComposingAppsScreen()
        }
    }

    // ==================== MAIN MENU (IDENTICAL TO GBOARD + VNCHKEY) ====================
    private val pickBgImageLauncher = registerForActivityResult(
        ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            try {
                val dest = java.io.File(filesDir, "custom_kb_bg.jpg")
                contentResolver.openInputStream(uri)?.use { input ->
                    dest.outputStream().use { output -> input.copyTo(output) }
                }
                prefs.customBgImagePath = dest.absolutePath
                Toast.makeText(this, tr("Đã đặt ảnh nền bàn phím", "Keyboard background updated"), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.THEME)
            } catch (e: Exception) {
                Toast.makeText(this, tr("Không thể đọc ảnh: ${e.message}", "Failed to load image: ${e.message}"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun tr(vi: String, en: String): String = if (prefs.uiLanguage == "en") en else vi

    private fun renderMainScreen() {
        toolbarTitle.text = tr("Cài đặt vnchFlex (Gboard)", "vnchFlex Settings (Gboard)")

        addSectionHeader(tr("Kích hoạt nhanh", "Quick actions"))
        addActionItem(
            title = tr("Chọn bàn phím (IME Picker)", "Choose keyboard (IME Picker)"),
            subtitle = tr("Chuyển sang bàn phím vnchFlex ngay lập tức", "Switch to vnchFlex keyboard immediately")
        ) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
            imm.showInputMethodPicker()
        }

        addSectionHeader(tr("Cài đặt bàn phím Gboard & vnchKey", "Gboard & vnchKey Settings"))
        addNavRow(
            title = tr("Ngôn ngữ & Bỏ dấu tự do (Telex)", "Languages & Free-order Telex"),
            subtitle = tr("Tiếng Việt (Telex) • Bỏ dấu tự do theo phong cách vnchKey", "Vietnamese (Telex) • Free-order diacritics (vnchKey style)"),
            target = Screen.LANGUAGES_VNCHKEY
        )
        addNavRow(
            title = tr("Tùy chọn (Preferences)", "Preferences"),
            subtitle = tr("Hàng phím số, nhấn giữ lấy ký hiệu, chiều cao, âm thanh, rung", "Number row, long-press symbols, height, sound, haptics"),
            target = Screen.PREFERENCES
        )
        addNavRow(
            title = tr("Giao diện (Theme)", "Theme"),
            subtitle = tr("Gboard Light / Dark, đường viền phím", "Gboard Light / Dark, key borders"),
            target = Screen.THEME
        )
        addNavRow(
            title = tr("Sửa văn bản (Text correction)", "Text correction"),
            subtitle = tr("Dải đề xuất, tự động sửa, tự động viết hoa, khôi phục Tiếng Anh", "Suggestion strip, auto-correction, auto-caps, English auto-restore"),
            target = Screen.TEXT_CORRECTION
        )
        val personalCount = dictStore.loadPersonalWords().size
        addNavRow(
            title = tr("Từ điển (Dictionary)", "Dictionary"),
            subtitle = tr("Từ điển cá nhân ($personalCount từ), đồng bộ & từ đã học", "Personal dictionary ($personalCount words), sync & learned words"),
            target = Screen.DICTIONARY
        )
        val macroCount = macroStore.load().size
        addNavRow(
            title = tr("Bảng gõ tắt / Macro (vnchKey)", "Text shortcuts / Macros (vnchKey)"),
            subtitle = if (prefs.macroEnabled) tr("Đang bật • $macroCount cụm từ viết tắt", "Enabled • $macroCount shortcuts") else tr("Đang tắt", "Disabled"),
            target = Screen.MACRO_EDITOR
        )
        addNavRow(
            title = tr("Nhập bằng cử chỉ (Glide typing)", "Glide typing"),
            subtitle = tr("Vuốt để nhập, vệt cử chỉ, vuốt xóa từ, di chuyển con trỏ", "Swipe to type, gesture trail, swipe delete, cursor control"),
            target = Screen.GLIDE_TYPING
        )
        addNavRow(
            title = tr("Nhập bằng giọng nói & Bảng nhớ tạm", "Voice typing & Clipboard"),
            subtitle = tr("Voice typing & Clipboard history", "Voice typing & Clipboard history"),
            target = Screen.VOICE_CLIPBOARD
        )
        addNavRow(
            title = tr("Sao lưu & khôi phục (Backup & restore)", "Backup & restore"),
            subtitle = tr("Xuất/nhập dữ liệu đã học, từ điển, macro, cài đặt", "Export/import learned data, dictionary, macros, settings"),
            target = Screen.BACKUP_RESTORE
        )
        addNavRow(
            title = tr("Nâng cao (Advanced)", "Advanced"),
            subtitle = tr("Xóa các từ đã học và đặt lại cài đặt", "Clear learned words and reset settings"),
            target = Screen.ADVANCED
        )
        val ver = runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.6.0"
        addNavRow(
            title = tr("Giới thiệu (About)", "About"),
            subtitle = tr("vnchFlex v$ver • Giao diện Gboard + Lõi vnchKey", "vnchFlex v$ver • Gboard UI + vnchKey Core"),
            target = Screen.ABOUT
        )
    }

    // ==================== 1. LANGUAGES & VNCHKEY FREE DIACRITICS (TELEX ONLY) ====================
    private fun renderNonComposingAppsScreen() {
        toolbarTitle.text = tr("Ứng dụng gõ trực tiếp", "Direct-commit apps")
        addSectionHeader(tr("Cơ chế hoạt động", "How it works"))
        val infoTv = TextView(this).apply {
            text = tr(
                "Ứng dụng trong danh sách này dùng chế độ cập nhật ký tự trực tiếp (không dùng composing span), giúp gõ Tiếng Việt và hiện gợi ý mượt mà trong ô chuyển khoản ngân hàng (ACB, VCB, Techcombank, MB...) hoặc Telegram.",
                "Apps in this list use direct character commit (no composing span) for smooth Vietnamese typing in banking apps (ACB, VCB, Techcombank, MB...) or Telegram."
            )
            textSize = 13f
            setTextColor(0xFF5F6368.toInt())
            setPadding(48, 8, 48, 20)
        }
        container.addView(infoTv)

        addSwitchItem(
            title = tr("Chế độ tương thích (Không xóa lùi)", "Compatibility mode (No backspace)"),
            subtitle = tr("Không gửi lệnh xóa lùi khi gõ từng phím trong danh sách ứng dụng bên dưới, vẫn hiện gợi ý có dấu", "Avoid sending backspace per keystroke in the apps below while keeping suggestions"),
            checked = prefs.bankingNoDeleteMode
        ) { checked ->
            prefs.bankingNoDeleteMode = checked
        }

        addActionItem(
            title = tr("+ Chọn từ ứng dụng đã cài trên máy", "+ Pick from installed apps"),
            subtitle = tr("Quét danh sách app trên điện thoại để thêm nhanh", "Scan installed apps on your device")
        ) { showInstalledAppsPickerDialog() }

        addActionItem(
            title = tr("+ Nhập tên gói (Package Name) thủ công", "+ Enter Package Name manually"),
            subtitle = tr("Ví dụ: mobile.acb.com.vn", "Example: mobile.acb.com.vn")
        ) { showManualPackageInputDialog() }

        addActionItem(
            title = tr("Khôi phục danh sách mặc định", "Restore default list"),
            subtitle = tr("Đặt lại danh sách app ngân hàng & Telegram chuẩn", "Reset to default banking & Telegram apps list")
        ) {
            prefs.resetNonComposingPackages()
            Toast.makeText(this, tr("Đã khôi phục danh sách mặc định", "Restored default list"), Toast.LENGTH_SHORT).show()
            navigateTo(Screen.NON_COMPOSING_APPS)
        }

        addSectionHeader(tr("Danh sách đang áp dụng (${prefs.nonComposingPackages.size})", "Active apps (${prefs.nonComposingPackages.size})"))
        val sortedPackages = prefs.nonComposingPackages.sorted()
        for (pkg in sortedPackages) {
            val appLabel = runCatching {
                val ai = packageManager.getApplicationInfo(pkg, 0)
                packageManager.getApplicationLabel(ai).toString()
            }.getOrNull()

            val displayTitle = if (appLabel != null) "$appLabel ($pkg)" else pkg
            addActionItem(
                title = displayTitle,
                subtitle = tr("Nhấn để xóa khỏi danh sách gõ trực tiếp", "Tap to remove from direct-commit list")
            ) {
                prefs.removeNonComposingPackage(pkg)
                Toast.makeText(this, tr("Đã xóa: $pkg", "Removed: $pkg"), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.NON_COMPOSING_APPS)
            }
        }
    }

    private fun showManualPackageInputDialog() {
        val etPkg = EditText(this).apply {
            hint = tr("Nhập package name (vd: mobile.acb.com.vn)", "Enter package name (e.g. mobile.acb.com.vn)")
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(etPkg)
        }
        AlertDialog.Builder(this)
            .setTitle(tr("Thêm ứng dụng gõ trực tiếp", "Add direct-commit app"))
            .setView(box)
            .setPositiveButton(tr("Thêm", "Add")) { _, _ ->
                val pkg = etPkg.text.toString().trim()
                if (pkg.isNotEmpty()) {
                    prefs.addNonComposingPackage(pkg)
                    navigateTo(Screen.NON_COMPOSING_APPS)
                }
            }
            .setNegativeButton(tr("Hủy", "Cancel"), null)
            .show()
    }

    private fun showInstalledAppsPickerDialog() {
        val pm = packageManager
        val launchIntent = android.content.Intent(android.content.Intent.ACTION_MAIN).apply {
            addCategory(android.content.Intent.CATEGORY_LAUNCHER)
        }
        val apps = pm.queryIntentActivities(launchIntent, 0)
            .mapNotNull { info ->
                val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                if (pkg == packageName) return@mapNotNull null
                val label = info.loadLabel(pm).toString()
                "$label\n$pkg" to pkg
            }
            .distinctBy { it.second }
            .sortedBy { it.first.lowercase() }

        if (apps.isEmpty()) {
            Toast.makeText(this, tr("Không tìm thấy ứng dụng nào", "No apps found"), Toast.LENGTH_SHORT).show()
            return
        }

        val labels = apps.map { it.first }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle(tr("Chọn ứng dụng trên máy", "Choose installed app"))
            .setItems(labels) { _, which ->
                val selectedPkg = apps[which].second
                prefs.addNonComposingPackage(selectedPkg)
                Toast.makeText(this, tr("Đã thêm $selectedPkg", "Added $selectedPkg"), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.NON_COMPOSING_APPS)
            }
            .setNegativeButton(tr("Đóng", "Close"), null)
            .show()
    }

    private fun renderLanguagesVnchKeyScreen() {
        toolbarTitle.text = tr("Ngôn ngữ & Bỏ dấu tự do", "Languages & Free-order Telex")

        addSectionHeader(tr("Bàn phím Tiếng Việt (Telex)", "Vietnamese Keyboard (Telex)"))
        addActionItem(
            title = tr("Kiểu gõ: Tiếng Việt (Telex)", "Input method: Vietnamese (Telex)"),
            subtitle = tr(
                "Dấu thanh: s (sắc), f (huyền), r (hỏi), x (ngã), j (nặng), z (xóa dấu) • Mũ/móc: aa, ee, oo, aw, ow, uw, dd",
                "Tones: s, f, r, x, j, z (remove) • Marks: aa, ee, oo, aw, ow, uw, dd"
            )
        ) {}

        addActionItem(
            title = tr("App dùng chế độ tương thích (xóa bằng KEYCODE_DEL)", "Compatibility mode apps (KEYCODE_DEL)"),
            subtitle = tr(
                "Tắt gạch chân composing cho app ngân hàng, Telegram hoặc app kén bàn phím (${prefs.nonComposingPackages.size} ứng dụng)",
                "Disable composing underline for banking apps, Telegram, or strict WebViews (${prefs.nonComposingPackages.size} apps)"
            )
        ) { navigateTo(Screen.NON_COMPOSING_APPS) }

        addSectionHeader(tr("Bỏ dấu tự do (Phong cách vnchKey)", "Free-order Diacritics (vnchKey style)"))
        addSwitchItem(
            title = tr("Bỏ dấu tự do (Free tone placement)", "Free tone placement"),
            subtitle = tr(
                "Cho phép gõ dấu thanh và dấu mũ/móc tự do ở cuối từ sau phụ âm cuối hoặc ngay sau nguyên âm (vd: vieetj hoặc vietej → việt)",
                "Place tone & vowel marks anywhere in the syllable (e.g. vieetj or vietej → việt)"
            ),
            checked = prefs.freeTonePlacement
        ) { prefs.freeTonePlacement = it }

        addSwitchItem(
            title = tr("Đặt dấu kiểu mới (oà, oè, uý)", "Modern tone placement (oà, oè, uý)"),
            subtitle = tr("Tắt để dùng kiểu cũ/cổ điển (òa, òe, úy)", "Disable to use classic placement (òa, òe, úy)"),
            checked = prefs.modernOrthography
        ) { prefs.modernOrthography = it }

        addSectionHeader(tr("Phương ngữ Nam Bộ & Tốc gõ phụ âm (vnchKey)", "Southern Dialect & Quick Telex (vnchKey)"))
        addSwitchItem(
            title = tr("Giao diện Tiếng Anh (English UI)", "English UI"),
            subtitle = tr("Chuyển đổi ngôn ngữ giao diện giữa Tiếng Việt và English", "Switch Settings UI language between Vietnamese and English"),
            checked = prefs.uiLanguage == "en"
        ) { isEn ->
            val lang = if (isEn) "en" else "vi"
            prefs.uiLanguage = lang
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(
                androidx.core.os.LocaleListCompat.forLanguageTags(lang)
            )
            recreate()
        }

        addSwitchItem(
            title = tr("Phương ngữ Nam Bộ & Phụ âm mở rộng (dz/f/j/w/z)", "Southern Dialect & Extended Consonants (dz/f/j/w/z)"),
            subtitle = tr("Cho phép gõ các từ Nam Bộ như dzìa, dzách, dzô, dzậy, dzọt, zậy, fải, wá... giống vnchKey", "Allow Southern dialect words like dzìa, dzách, dzô, fải, wá... (vnchKey style)"),
            checked = prefs.southernDialectAndGenZ
        ) { prefs.southernDialectAndGenZ = it }

        addSwitchItem(
            title = tr("Biến phím w đứng sau thành ư (Non-Start)", "Convert non-leading w to ư (Non-Start)"),
            subtitle = tr("Giữ nguyên w ở đầu từ, chỉ biến w đứng sau thành ư (tắt để giữ nguyên mọi phím w)", "Keep leading w, convert trailing w to ư (disable to keep all w keys)"),
            checked = prefs.typeWToUMode == 0
        ) { prefs.typeWToUMode = if (it) 0 else 2 }

        addSwitchItem(
            title = tr("Tốc gõ phụ âm đầu (cc/gg/qq)", "Quick initial consonants (cc/gg/qq)"),
            subtitle = tr("Gõ nhanh cc → ch, gg → gi, qq → qu", "Fast typing: cc → ch, gg → gi, qq → qu"),
            checked = prefs.quickTelex
        ) { prefs.quickTelex = it }

        addSwitchItem(
            title = tr("Tốc gõ phụ âm cuối (-g/-h/-k)", "Quick final consonants (-g/-h/-k)"),
            subtitle = tr("Gõ nhanh ở cuối âm tiết: -g → -ng, -h → -nh, -k → -c", "Fast coda: -g → -ng, -h → -nh, -k → -c"),
            checked = prefs.relaxedCoda
        ) { prefs.relaxedCoda = it }
    }

    // ==================== 2. GBOARD PREFERENCES (TÙY CHỌN) ====================
    private fun renderPreferencesScreen() {
        toolbarTitle.text = tr("Tùy chọn (Preferences)", "Preferences")

        addSectionHeader(tr("Phím (Keys)", "Keys"))
        addSwitchItem(
            title = tr("Hàng phím số (Number row)", "Number row"),
            subtitle = tr("Luôn hiển thị hàng phím số 1–0 ở hàng trên cùng (chỉ hiển thị số giống Gboard)", "Always show number row 1–0 at the top"),
            checked = prefs.showNumberRow
        ) { prefs.showNumberRow = it }

        addSwitchItem(
            title = tr("Hiện phím chuyển đổi ngôn ngữ", "Show language switch key"),
            subtitle = tr("Hiển thị nút chuyển ngôn ngữ ở hàng dưới cùng", "Show language switch button on the bottom row"),
            checked = prefs.showLanguageSwitchKey
        ) { prefs.showLanguageSwitchKey = it }

        val langIconOptions = listOf(
            tr("Logo vnchFlex (mặc định)", "vnchFlex Logo (default)") to "logo",
            tr("V/E VnCharKey (theo ngôn ngữ)", "V/E VnCharKey (by language)") to "ev",
            "Globe" to "globe",
            "Logo VnCharKey" to "vncharkey_logo",
        )
        val currentLangIconLabel = langIconOptions.firstOrNull { it.second == prefs.langSwitchKeyIcon }?.first
            ?: tr("Logo vnchFlex (mặc định)", "vnchFlex Logo (default)")
        addSingleChoiceItem(
            title = tr("Biểu tượng phím chuyển ngôn ngữ", "Language switch key icon"),
            currentValue = currentLangIconLabel,
            options = langIconOptions,
            selectedKey = prefs.langSwitchKeyIcon
        ) {
            prefs.langSwitchKeyIcon = it
            navigateTo(Screen.PREFERENCES)
        }

        addSwitchItem(
            title = tr("Hiện nút \"Bỏ dấu\" trên thanh gợi ý", "Show \"Strip accents\" button on suggestion bar"),
            subtitle = tr("Hiển thị nút Bỏ dấu nhanh ở góc trái thanh công cụ (tắt mặc định để rộng chỗ cho gợi ý từ)", "Show quick strip-accents button on the left of the toolbar"),
            checked = prefs.showStripDiacriticsButton
        ) { prefs.showStripDiacriticsButton = it }

        addSwitchItem(
            title = tr("Nhấn giữ để lấy ký hiệu (Long press for symbols)", "Long press for symbols"),
            subtitle = tr("Hiển thị ký hiệu phụ trên phím chữ và nhấn giữ để nhập trực tiếp ký hiệu đó", "Show secondary symbols on letter keys and long-press to insert"),
            checked = prefs.longPressForSymbols
        ) { prefs.longPressForSymbols = it }

        addSectionHeader(tr("Bố cục (Layout)", "Layout"))
        val heightOptions = listOf(
            tr("Tự động (Auto)", "Auto") to "auto",
            tr("Rất thấp (Extra-short)", "Extra-short") to "extra_short",
            tr("Thấp (Short)", "Short") to "short",
            tr("Hơi thấp (Mid-short)", "Mid-short") to "mid_short",
            tr("Bình thường (Normal)", "Normal") to "normal",
            tr("Hơi cao (Mid-tall)", "Mid-tall") to "mid_tall",
            tr("Cao (Tall)", "Tall") to "tall",
            tr("Rất cao (Extra-tall)", "Extra-tall") to "extra_tall",
        )
        val currentHeightLabel = heightOptions.firstOrNull { it.second == prefs.keyboardHeight }?.first ?: tr("Bình thường (Normal)", "Normal")
        addSingleChoiceItem(
            title = tr("Chiều cao bàn phím (Keyboard height)", "Keyboard height"),
            currentValue = currentHeightLabel,
            options = heightOptions,
            selectedKey = prefs.keyboardHeight
        ) {
            prefs.keyboardHeight = it
            navigateTo(Screen.PREFERENCES)
        }

        val dotOptions = listOf(
            tr("Dấu chấm (.) — Mặc định", "Period (.) — Default") to ".",
            tr("A còng (@)", "At (@)") to "@",
            tr("Gạch chéo (/)", "Slash (/)") to "/",
            tr("Chấm than (!)", "Exclamation (!)") to "!",
            tr("Chấm hỏi (?)", "Question (?)") to "?",
            tr("Gạch ngang (-)", "Hyphen (-)") to "-"
        )
        val currentDotLabel = dotOptions.firstOrNull { it.second == prefs.dotKeySymbol }?.first ?: tr("Dấu chấm (.) — Mặc định", "Period (.) — Default")
        addSingleChoiceItem(
            title = tr("Ký tự phím dấu chấm (hàng dưới)", "Period key symbol (bottom row)"),
            currentValue = currentDotLabel,
            options = dotOptions,
            selectedKey = prefs.dotKeySymbol
        ) {
            prefs.dotKeySymbol = it
            navigateTo(Screen.PREFERENCES)
        }

        val bottomPadOptions = listOf(
            tr("Tự động (Auto) — Mặc định", "Auto — Default") to "-1",
            tr("0dp (Sát đáy)", "0dp (None)") to "0",
            tr("6dp (Nhẹ)", "6dp (Light)") to "6",
            "12dp" to "12",
            tr("20dp (Vừa)", "20dp (Medium)") to "20",
            "28dp (Gesture Bar)" to "28",
            tr("36dp (Cao)", "36dp (High)") to "36",
            tr("44dp (Rất cao)", "44dp (Extra high)") to "44"
        )
        val currentPadLabel = bottomPadOptions.firstOrNull { it.second == prefs.bottomPaddingDp.toString() }?.first ?: "${prefs.bottomPaddingDp}dp"
        addSingleChoiceItem(
            title = tr("Đệm đáy bàn phím (Bottom padding)", "Bottom padding"),
            currentValue = currentPadLabel,
            options = bottomPadOptions,
            selectedKey = prefs.bottomPaddingDp.toString()
        ) {
            prefs.bottomPaddingDp = it.toIntOrNull() ?: -1
            navigateTo(Screen.PREFERENCES)
        }

        val oneHandedOptions = listOf(
            tr("Tắt (Off)", "Off") to "off",
            tr("Tay trái (Left-handed)", "Left-handed") to "left",
            tr("Tay phải (Right-handed)", "Right-handed") to "right",
        )
        val currentOneHandedLabel = oneHandedOptions.firstOrNull { it.second == prefs.oneHandedMode }?.first ?: tr("Tắt (Off)", "Off")
        addSingleChoiceItem(
            title = tr("Chế độ một tay (One-handed mode)", "One-handed mode"),
            currentValue = currentOneHandedLabel,
            options = oneHandedOptions,
            selectedKey = prefs.oneHandedMode
        ) {
            prefs.oneHandedMode = it
            navigateTo(Screen.PREFERENCES)
        }

        val splitOptions = listOf(
            tr("Tự động (Tablet >= 600dp)", "Auto (Tablet >= 600dp)") to "auto",
            tr("Luôn bật (Split)", "Always on (Split)") to "on",
            tr("Tắt (Off)", "Off") to "off"
        )
        val currentSplitLabel = splitOptions.firstOrNull { it.second == prefs.splitKeyboardMode }?.first ?: tr("Tự động (Tablet >= 600dp)", "Auto (Tablet >= 600dp)")
        addSingleChoiceItem(
            title = tr("Bố cục tách đôi (Split keyboard)", "Split keyboard layout"),
            currentValue = currentSplitLabel,
            options = splitOptions,
            selectedKey = prefs.splitKeyboardMode
        ) {
            prefs.splitKeyboardMode = it
            navigateTo(Screen.PREFERENCES)
        }

        addSectionHeader(tr("Nhấn phím (Key press)", "Key press"))
        addSwitchItem(
            title = tr("Phát âm thanh khi nhấn phím", "Sound on keypress"),
            subtitle = tr("Phát âm thanh nhẹ khi chạm phím", "Play sound on keypress"),
            checked = prefs.soundOnKeypress
        ) { prefs.soundOnKeypress = it }

        addSliderItem(
            title = tr("Âm lượng khi nhấn phím", "Keypress sound volume"),
            unit = "%",
            min = 0,
            max = 100,
            current = prefs.soundVolume
        ) { prefs.soundVolume = it }

        addSwitchItem(
            title = tr("Báo rung khi nhấn phím", "Haptic feedback on keypress"),
            subtitle = tr("Rung nhẹ khi chạm phím", "Vibrate on keypress"),
            checked = prefs.hapticOnKeypress
        ) { prefs.hapticOnKeypress = it }

        addSliderItem(
            title = tr("Cường độ rung khi nhấn phím", "Keypress vibration strength"),
            unit = " ms",
            min = 0,
            max = 100,
            current = prefs.vibrationStrengthMs
        ) { prefs.vibrationStrengthMs = it }

        addSwitchItem(
            title = tr("Phóng to khi nhấn phím", "Popup on keypress"),
            subtitle = tr("Hiện bong bóng xem trước ký tự khi chạm", "Show key preview popup on keypress"),
            checked = prefs.popupOnKeypress
        ) { prefs.popupOnKeypress = it }

        addSliderItem(
            title = tr("Độ trễ nhấn giữ phím (Key long press delay)", "Key long press delay"),
            unit = " ms",
            min = 100,
            max = 700,
            current = prefs.longPressDelayMs
        ) { prefs.longPressDelayMs = it }
    }

    // ==================== 3. GBOARD THEME (GIAO DIỆN) ====================
    private fun renderThemeScreen() {
        toolbarTitle.text = tr("Giao diện (Theme)", "Theme")

        addSectionHeader(tr("Chủ đề Gboard", "Gboard Themes"))
        val themes = listOf(
            tr("Gboard Sáng (Default Light)", "Gboard Light (Default)") to "gboard_light",
            tr("Gboard Tối (Default Dark)", "Gboard Dark") to "gboard_dark",
            tr("Material You (Theo hệ thống)", "Material You (System)") to "material_you",
        )
        val currentThemeLabel = themes.firstOrNull { it.second == prefs.themeMode }?.first ?: tr("Gboard Sáng (Default Light)", "Gboard Light (Default)")
        addSingleChoiceItem(
            title = tr("Chủ đề màu sắc", "Color theme"),
            currentValue = currentThemeLabel,
            options = themes,
            selectedKey = prefs.themeMode
        ) {
            prefs.themeMode = it
            navigateTo(Screen.THEME)
        }

        addSwitchItem(
            title = tr("Đường viền phím (Key borders)", "Key borders"),
            subtitle = tr("Hiển thị khung bo tròn và bóng đổ cho từng phím chuẩn Gboard", "Show rounded borders and shadows on keys"),
            checked = prefs.keyBorders
        ) { prefs.keyBorders = it }

        addSectionHeader(tr("Ảnh nền tùy chỉnh (Custom Theme)", "Custom Background"))
        val hasBg = prefs.customBgImagePath.isNotEmpty() && java.io.File(prefs.customBgImagePath).exists()
        addActionItem(
            title = tr("Chọn ảnh nền từ thư viện", "Pick background image"),
            subtitle = if (hasBg) tr("Đang dùng ảnh nền tùy chỉnh", "Custom background active") else tr("Chưa chọn ảnh nền", "No background image")
        ) { pickBgImageLauncher.launch("image/*") }

        if (hasBg) {
            addActionItem(
                title = tr("Xóa ảnh nền", "Remove background image"),
                subtitle = tr("Quay lại nền màu mặc định của chủ đề", "Revert to default theme background")
            ) {
                java.io.File(prefs.customBgImagePath).delete()
                prefs.customBgImagePath = ""
                navigateTo(Screen.THEME)
            }
            addSliderItem(
                title = tr("Độ tối phủ ảnh nền", "Background dimming"),
                min = 0,
                max = 90,
                current = prefs.customBgDimPercent,
                unit = "%"
            ) { prefs.customBgDimPercent = it }
        }
    }

    // ==================== 4. GBOARD TEXT CORRECTION (SỬA VĂN BẢN) ====================
    private fun renderTextCorrectionScreen() {
        toolbarTitle.text = tr("Sửa văn bản (Text correction)", "Text correction")

        addSectionHeader(tr("Đề xuất (Suggestions)", "Suggestions"))
        addSwitchItem(
            title = tr("Hiển thị dải đề xuất (Show suggestion strip)", "Show suggestion strip"),
            subtitle = tr("Hiển thị thanh gợi ý 3 từ và công cụ nhanh phía trên bàn phím", "Show 3-word suggestion bar and quick tools above keyboard"),
            checked = prefs.showSuggestionStrip
        ) { prefs.showSuggestionStrip = it }

        addSwitchItem(
            title = tr("Đề xuất từ tiếp theo Trigram (Next-word suggestions)", "Next-word suggestions (Trigram)"),
            subtitle = tr("Dự đoán từ kế tiếp bằng mô hình ngôn ngữ Trigram (2 từ trước) & Bigram có tự học", "Predict next word using self-learning Trigram & Bigram language model"),
            checked = prefs.nextWordSuggestions
        ) { prefs.nextWordSuggestions = it }

        addSwitchItem(
            title = tr("Hiển thị đề xuất biểu tượng cảm xúc", "Show emoji suggestions"),
            subtitle = tr("Đề xuất emoji khi đang nhập từ khóa tương ứng", "Suggest emojis while typing matching keywords"),
            checked = prefs.showEmojiSuggestions
        ) { prefs.showEmojiSuggestions = it }

        addSectionHeader(tr("Sửa lỗi (Corrections)", "Corrections"))
        addSwitchItem(
            title = tr("Tự động sửa (Auto-correction)", "Auto-correction"),
            subtitle = tr("Phím cách và dấu câu tự động sửa các từ gõ sai", "Space and punctuation automatically correct mistyped words"),
            checked = prefs.autoCorrection
        ) { prefs.autoCorrection = it }

        addSwitchItem(
            title = tr("Tự động khôi phục Tiếng Anh (Auto-restore English)", "Auto-restore English"),
            subtitle = tr("Trả về từ Tiếng Anh gốc khi bấm Space nếu từ sau Telex không hợp lệ (vd: saw → să → saw)", "Restore original English word on Space if Telex result is invalid (e.g. saw → să → saw)"),
            checked = prefs.autoRestoreEnglish
        ) { prefs.autoRestoreEnglish = it }

        addSwitchItem(
            title = tr("Chế độ Developer (Developer Mode)", "Developer Mode"),
            subtitle = tr("Ưu tiên giữ/khôi phục từ kỹ thuật Tiếng Anh thông dụng (docs, test, list, cost, port, host, rust, git...)", "Prefer restoring common English tech words (docs, test, list, cost, port, host, rust, git...)"),
            checked = prefs.developerMode
        ) { prefs.developerMode = it }

        addSwitchItem(
            title = tr("Hoàn tác tự động sửa khi nhấn xóa lùi", "Undo auto-correct on backspace"),
            subtitle = tr("Hoàn tác từ vừa tự sửa khi bấm Backspace ngay lập tức", "Revert auto-corrected word when pressing Backspace immediately"),
            checked = prefs.undoAutoCorrectOnBackspace
        ) { prefs.undoAutoCorrectOnBackspace = it }

        addSwitchItem(
            title = tr("Tự động thêm dấu cách sau dấu câu", "Auto-space after punctuation"),
            subtitle = tr("Tự động chèn dấu cách sau dấu phẩy, chấm, chấm hỏi, chấm than", "Automatically insert space after comma, period, ?, !"),
            checked = prefs.autoSpaceAfterPunctuation
        ) { prefs.autoSpaceAfterPunctuation = it }

        addSwitchItem(
            title = tr("Tự động viết hoa (Auto-capitalization)", "Auto-capitalization"),
            subtitle = tr("Viết hoa chữ cái đầu tiên của mỗi câu", "Capitalize the first word of each sentence"),
            checked = prefs.autoCapitalization
        ) { prefs.autoCapitalization = it }

        addSwitchItem(
            title = tr("Nhấn đúp dấu cách để thêm dấu chấm", "Double-space period"),
            subtitle = tr("Nhấn đúp vào phím cách để chèn dấu chấm theo sau là khoảng trắng", "Double-tap spacebar to insert a period followed by a space"),
            checked = prefs.doubleSpacePeriod
        ) { prefs.doubleSpacePeriod = it }

        addSwitchItem(
            title = tr("Kiểm tra chánh tả (Spell check)", "Spell check"),
            subtitle = tr("Đánh dấu các từ sai chánh tả khi nhập", "Underline misspelled words while typing"),
            checked = prefs.spellCheck
        ) { prefs.spellCheck = it }
    }

    // ==================== 5. GBOARD DICTIONARY (TỪ ĐIỂN & TỪ ĐIỂN CÁ NHÂN) ====================
    private fun renderDictionaryScreen() {
        toolbarTitle.text = tr("Từ điển (Dictionary)", "Dictionary")

        addSectionHeader(tr("Quản lý từ điển Gboard", "Gboard Dictionary Management"))
        val count = dictStore.loadPersonalWords().size
        addNavRow(
            title = tr("Từ điển cá nhân (Personal dictionary)", "Personal dictionary"),
            subtitle = tr("Tiếng Việt (vi_VN) • $count từ và lối tắt", "Vietnamese (vi_VN) • $count words & shortcuts"),
            target = Screen.PERSONAL_DICTIONARY
        )

        val whitelistCount = prefs.englishWhitelist.size
        addNavRow(
            title = tr("Từ ngoại lệ không bỏ dấu (Whitelist)", "Raw-text Whitelist (no diacritics)"),
            subtitle = tr("Giữ nguyên raw text khi gõ (vd: telegram, tele...) • $whitelistCount từ", "Keep raw text when typing (e.g. telegram, tele...) • $whitelistCount words"),
            target = Screen.ENGLISH_WHITELIST
        )

        addActionItem(
            title = tr("Học từ văn bản mẫu (Dán đoạn văn)", "Learn from sample text (Paste)"),
            subtitle = tr("Dán email, ghi chú hoặc đoạn chat để bàn phím học ngay cách dùng từ & cụm từ của bạn", "Paste notes or chats to train local word & phrase suggestions")
        ) {
            showCorpusPasteDialog()
        }

        addActionItem(
            title = tr("Học từ file văn bản (.txt)", "Learn from text file (.txt)"),
            subtitle = tr("Chọn file .txt trên máy để huấn luyện gợi ý từ & Trigram cục bộ", "Pick a .txt file on your device to train local Trigram suggestions")
        ) {
            importCorpusFileLauncher.launch(arrayOf("text/plain", "text/*"))
        }

        addActionItem(
            title = tr("Xóa các từ đã học (Delete learned words)", "Delete learned words"),
            subtitle = tr("Xóa toàn bộ các từ mà bàn phím đã tự động học trong quá trình gõ", "Clear all words automatically learned while typing")
        ) {
            AlertDialog.Builder(this)
                .setTitle(tr("Xóa các từ đã học?", "Delete learned words?"))
                .setMessage(tr("Thao tác này sẽ xóa tất cả từ gợi ý đã học khỏi thiết bị.", "This will remove all learned suggestion words from this device."))
                .setPositiveButton(tr("Xóa", "Delete")) { _, _ ->
                    dictStore.clearLearnedWords()
                    Toast.makeText(this, tr("Đã xóa các từ đã học", "Cleared learned words"), Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show()
        }
    }

    private fun renderPersonalDictionaryScreen() {
        toolbarTitle.text = tr("Từ điển cá nhân", "Personal dictionary")

        addSectionHeader(tr("Thêm từ vào Từ điển cá nhân", "Add to Personal dictionary"))
        addActionItem(
            title = tr("+ Thêm từ mới (Add word)", "+ Add word"),
            subtitle = tr("Nhập từ hoặc cụm từ kèm lối tắt không bắt buộc (giống Gboard)", "Enter a word or phrase with an optional shortcut")
        ) {
            showPersonalWordDialog(null)
        }

        val words = dictStore.loadPersonalWords()
        addSectionHeader(tr("Danh sách từ cá nhân (${words.size})", "Personal words (${words.size})"))
        words.forEach { item ->
            val sub = if (item.shortcut.isNotEmpty()) tr("Lối tắt: ${item.shortcut} • ${item.locale}", "Shortcut: ${item.shortcut} • ${item.locale}") else item.locale
            addActionItem(
                title = item.word,
                subtitle = sub
            ) {
                showPersonalWordDialog(item)
            }
        }
    }

    private fun showPersonalWordDialog(existing: PersonalWord?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etWord = EditText(this).apply {
            hint = tr("Từ hoặc cụm từ (vd: Việt Nam)", "Word or phrase (e.g. Vietnam)")
            setText(existing?.word.orEmpty())
        }
        val etShortcut = EditText(this).apply {
            hint = tr("Lối tắt không bắt buộc (vd: vn)", "Optional shortcut (e.g. vn)")
            setText(existing?.shortcut.orEmpty())
        }
        layout.addView(etWord)
        layout.addView(etShortcut)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) tr("Thêm vào Từ điển cá nhân", "Add to Personal dictionary") else tr("Sửa từ cá nhân", "Edit personal word"))
            .setView(layout)
            .setPositiveButton(tr("Lưu", "Save")) { _, _ ->
                val word = etWord.text.toString().trim()
                val sc = etShortcut.text.toString().trim()
                if (word.isNotEmpty()) {
                    if (existing != null && !existing.word.equals(word, ignoreCase = true)) {
                        dictStore.removePersonalWord(existing.word)
                    }
                    dictStore.addPersonalWord(word, sc)
                    navigateTo(Screen.PERSONAL_DICTIONARY)
                }
            }
            .setNegativeButton(tr("Hủy", "Cancel"), null)

        if (existing != null) {
            builder.setNeutralButton(tr("Xóa", "Delete")) { _, _ ->
                dictStore.removePersonalWord(existing.word)
                navigateTo(Screen.PERSONAL_DICTIONARY)
            }
        }
        builder.show()
    }

    // ==================== 6. VNCHKEY MACRO EDITOR (BẢNG GÕ TẮT CÁ NHÂN) ====================
    private fun renderEnglishWhitelistScreen() {
        toolbarTitle.text = tr("Từ ngoại lệ không bỏ dấu", "Raw-text Whitelist")

        addSectionHeader(tr("Thêm từ giữ nguyên raw text", "Add raw-text word"))
        addActionItem(
            title = tr("+ Thêm từ mới vào Whitelist", "+ Add word to Whitelist"),
            subtitle = tr("Các từ này sẽ không bao giờ bị chuyển sang Tiếng Việt khi gõ", "These words will never be converted to Vietnamese")
        ) {
            val input = EditText(this).apply {
                hint = tr("Ví dụ: telegram, tele, docker...", "Example: telegram, tele, docker...")
                setSingleLine(true)
            }
            AlertDialog.Builder(this)
                .setTitle(tr("Thêm từ vào Whitelist", "Add to Whitelist"))
                .setView(input)
                .setPositiveButton(tr("Thêm", "Add")) { _, _ ->
                    val word = input.text.toString().trim().lowercase()
                    if (word.isNotEmpty()) {
                        prefs.englishWhitelist = prefs.englishWhitelist + word
                        navigateTo(Screen.ENGLISH_WHITELIST)
                    }
                }
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show()
        }

        val words = prefs.englishWhitelist.sorted()
        addSectionHeader(tr("Danh sách từ (${words.size})", "Word list (${words.size})"))
        if (words.isEmpty()) {
            addActionItem(tr("Chưa có từ ngoại lệ nào", "No whitelisted words yet"), tr("Nhấn '+ Thêm từ mới' ở trên để thêm", "Tap '+ Add word to Whitelist' above")) {}
        } else {
            words.forEach { word ->
                addActionItem(
                    title = word,
                    subtitle = tr("Chạm để xóa khỏi Whitelist", "Tap to remove from Whitelist")
                ) {
                    prefs.englishWhitelist = prefs.englishWhitelist - word
                    navigateTo(Screen.ENGLISH_WHITELIST)
                }
            }
        }
    }

    private fun renderMacroEditorScreen() {
        toolbarTitle.text = tr("Bảng gõ tắt / Macro (vnchKey)", "Text shortcuts / Macros (vnchKey)")

        addSectionHeader(tr("Cấu hình gõ tắt", "Macro settings"))
        addSwitchItem(
            title = tr("Bật Bảng gõ tắt (Macro Expansion)", "Enable Macro Expansion"),
            subtitle = tr("Gõ từ viết tắt rồi nhấn phím Cách hoặc dấu câu để tự động bung cụm từ", "Type a shortcut then press Space or punctuation to expand"),
            checked = prefs.macroEnabled
        ) { prefs.macroEnabled = it }

        addActionItem(
            title = tr("+ Thêm phím tắt mới", "+ Add new shortcut"),
            subtitle = tr("Hỗ trợ thích ứng chữ HOA/Thường tự động (hn → Hà Nội, HN → HÀ NỘI) và biến {date}, {time}", "Supports auto-case (hn → Hà Nội, HN → HÀ NỘI) and {date}, {time}")
        ) {
            showMacroDialog(null)
        }

        addActionItem(
            title = tr("Xuất / Sao chép Macro JSON (macros.json)", "Export / Copy Macro JSON (macros.json)"),
            subtitle = tr("Sao chép toàn bộ bảng gõ tắt sang JSON để dùng chung với vnchKey", "Copy all macros as JSON to share with vnchKey")
        ) {
            val json = macroStore.exportJson()
            val cm = getSystemService(CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("macros.json", json))
            Toast.makeText(this, tr("Đã sao chép macros.json vào Clipboard", "Copied macros.json to Clipboard"), Toast.LENGTH_SHORT).show()
        }

        addActionItem(
            title = tr("Nhập Macro từ JSON (Import macros.json)", "Import Macros from JSON"),
            subtitle = tr("Dán nội dung JSON từ vnchKey để nhập nhanh vào bảng gõ tắt", "Paste JSON from vnchKey to import shortcuts")
        ) {
            val etJson = EditText(this).apply {
                hint = "{\"hn\": \"Hà Nội\", \"sg\": \"Sài Gòn\"}"
                minLines = 4
            }
            AlertDialog.Builder(this)
                .setTitle(tr("Nhập Macro từ JSON", "Import Macros from JSON"))
                .setView(etJson)
                .setPositiveButton(tr("Nhập", "Import")) { _, _ ->
                    val count = runCatching { macroStore.importJson(etJson.text.toString()) }.getOrDefault(0)
                    Toast.makeText(this, tr("Đã nhập $count phím tắt", "Imported $count shortcuts"), Toast.LENGTH_SHORT).show()
                    navigateTo(Screen.MACRO_EDITOR)
                }
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show()
        }

        addActionItem(
            title = tr("Khôi phục danh sách gõ tắt mặc định (vnchKey)", "Restore default shortcuts (vnchKey)"),
            subtitle = tr("Khôi phục 40+ từ viết tắt Tiếng Việt thông dụng (hn, sg, dc, ko, sđt...)", "Restore 40+ common Vietnamese shortcuts (hn, sg, dc, ko, sđt...)")
        ) {
            AlertDialog.Builder(this)
                .setTitle(tr("Khôi phục mặc định?", "Restore defaults?"))
                .setMessage(tr("Toàn bộ bảng gõ tắt sẽ trở về danh sách chuẩn của vnchKey.", "All shortcuts will be reset to vnchKey defaults."))
                .setPositiveButton(tr("Khôi phục", "Restore")) { _, _ ->
                    macroStore.resetToDefaults()
                    navigateTo(Screen.MACRO_EDITOR)
                }
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show()
        }

        val macros = macroStore.load()
        addSectionHeader(tr("Danh sách phím tắt (${macros.size} cụm từ)", "Shortcuts (${macros.size})"))
        macros.forEach { macro ->
            addActionItem(
                title = "${macro.shortcut}  →  ${macro.expansion}",
                subtitle = tr("Chạm để chỉnh sửa hoặc xóa", "Tap to edit or delete")
            ) {
                showMacroDialog(macro)
            }
        }
    }

    private fun showMacroDialog(existing: Macro?) {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
        }
        val etShortcut = EditText(this).apply {
            hint = tr("Từ viết tắt (vd: hn, cty, addr)", "Shortcut (e.g. hn, cty, addr)")
            setText(existing?.shortcut.orEmpty())
        }
        val etExpansion = EditText(this).apply {
            hint = tr("Cụm từ thay thế (vd: Hà Nội)", "Replacement phrase (e.g. Hà Nội)")
            setText(existing?.expansion.orEmpty())
        }
        layout.addView(etShortcut)
        layout.addView(etExpansion)

        val builder = AlertDialog.Builder(this)
            .setTitle(if (existing == null) tr("Thêm phím tắt mới", "Add new shortcut") else tr("Chỉnh sửa phím tắt", "Edit shortcut"))
            .setView(layout)
            .setPositiveButton(tr("Lưu", "Save")) { _, _ ->
                val sc = etShortcut.text.toString().trim().lowercase()
                val exp = etExpansion.text.toString().trim()
                when {
                    sc.isEmpty() || exp.isEmpty() -> {
                        Toast.makeText(this, tr("Vui lòng nhập đủ từ viết tắt và cụm từ thay thế", "Please enter both shortcut and replacement"), Toast.LENGTH_SHORT).show()
                    }
                    sc.any { it.isWhitespace() } -> {
                        Toast.makeText(this, tr("Từ viết tắt không được chứa khoảng trắng", "Shortcut cannot contain spaces"), Toast.LENGTH_SHORT).show()
                    }
                    else -> {
                        val list = macroStore.load().toMutableList()
                        if (existing != null) {
                            list.removeAll { it.shortcut.equals(existing.shortcut, ignoreCase = true) }
                        }
                        list.removeAll { it.shortcut.equals(sc, ignoreCase = true) }
                        list.add(0, Macro(sc, exp))
                        macroStore.save(list)
                        Toast.makeText(this, tr("Đã lưu phím tắt: $sc → $exp", "Saved shortcut: $sc → $exp"), Toast.LENGTH_SHORT).show()
                        container.post { navigateTo(Screen.MACRO_EDITOR) }
                    }
                }
            }
            .setNegativeButton(tr("Hủy", "Cancel"), null)

        if (existing != null) {
            builder.setNeutralButton(tr("Xóa", "Delete")) { _, _ ->
                val list = macroStore.load().filterNot { it.shortcut.equals(existing.shortcut, ignoreCase = true) }
                macroStore.save(list)
                container.post { navigateTo(Screen.MACRO_EDITOR) }
            }
        }
        builder.show()
    }

    // ==================== 7. GLIDE TYPING ====================
    private fun renderGlideTypingScreen() {
        toolbarTitle.text = tr("Nhập bằng cử chỉ (Glide typing)", "Glide typing")

        addSectionHeader(tr("Cử chỉ Gboard", "Gboard Gestures"))
        addSwitchItem(
            title = tr("Bật nhập bằng cử chỉ (Enable glide typing)", "Enable glide typing"),
            subtitle = tr("Nhập từ bằng cách trượt ngón tay qua các chữ cái", "Input a word by sliding through the letters"),
            checked = prefs.enableGlideTyping
        ) { prefs.enableGlideTyping = it }

        addSwitchItem(
            title = tr("Hiển thị vệt cử chỉ (Show gesture trail)", "Show gesture trail"),
            subtitle = tr("Hiện đường dẫn màu xanh khi lướt trên bàn phím", "Show blue trail when gliding across keys"),
            checked = prefs.showGestureTrail
        ) { prefs.showGestureTrail = it }

        addSliderItem(
            title = tr("Độ nhạy vuốt (nhỏ = nhạy hơn)", "Glide sensitivity (lower = more sensitive)"),
            unit = " dp",
            min = 14,
            max = 36,
            current = prefs.glideSensitivityDp
        ) { prefs.glideSensitivityDp = it }

        addSwitchItem(
            title = tr("Bật xóa bằng cử chỉ (Enable gesture delete)", "Enable gesture delete"),
            subtitle = tr("Trượt sang trái từ phím xóa lùi để xóa nhanh cả từ", "Slide left from backspace to delete words quickly"),
            checked = prefs.enableGestureDelete
        ) { prefs.enableGestureDelete = it }

        addSwitchItem(
            title = tr("Bật điều khiển con trỏ bằng cử chỉ", "Enable gesture cursor control"),
            subtitle = tr("Di chuyển con trỏ bằng cách trượt ngang trên phím cách", "Slide horizontally across the space bar to move the cursor"),
            checked = prefs.enableGestureCursorControl
        ) { prefs.enableGestureCursorControl = it }
    }

    // ==================== 8. VOICE & CLIPBOARD ====================
    private fun renderVoiceClipboardScreen() {
        toolbarTitle.text = tr("Giọng nói & Bảng nhớ tạm", "Voice typing & Clipboard")

        addSectionHeader(tr("Nhập bằng giọng nói (Voice typing)", "Voice typing"))
        addSwitchItem(
            title = tr("Sử dụng tính năng nhập bằng giọng nói", "Use voice typing"),
            subtitle = tr("Hiển thị nút micro trên thanh gợi ý Gboard", "Show mic button on the suggestion bar"),
            checked = prefs.enableVoiceTyping
        ) { prefs.enableVoiceTyping = it }

        addSectionHeader(tr("Bảng nhớ tạm (Clipboard)", "Clipboard"))
        addSwitchItem(
            title = tr("Bật Bảng nhớ tạm Gboard", "Enable Clipboard history"),
            subtitle = tr("Hiển thị văn bản đã sao chép gần đây trên thanh công cụ", "Show recently copied text in the toolbar"),
            checked = prefs.enableClipboardHistory
        ) { prefs.enableClipboardHistory = it }
    }

    // ==================== 8.5 BACKUP & RESTORE ====================
    private fun renderBackupRestoreScreen() {
        toolbarTitle.text = tr("Sao lưu & khôi phục", "Backup & restore")

        addSectionHeader(tr("Xuất dữ liệu (Export)", "Export data"))
        addActionItem(
            title = tr("Xuất tất cả dữ liệu", "Export all data"),
            subtitle = tr("Cài đặt, macro/gõ tắt, từ điển cá nhân, từ đã học, n-gram", "Settings, macros, personal dictionary, learned words, n-grams")
        ) { exportBackup() }

        addSectionHeader(tr("Nhập dữ liệu (Import)", "Import data"))
        addActionItem(
            title = tr("Nhập dữ liệu từ file JSON", "Import from JSON file"),
            subtitle = tr("Chọn file backup vnchFlex để gộp hoặc thay thế dữ liệu", "Pick a vnchFlex backup file to merge or replace data")
        ) { confirmAndPickImport() }

        addSectionHeader(tr("Sao lưu tự động (Auto-Backup)", "Auto-Backup"))
        addSwitchItem(
            title = tr("Tự động sao lưu nội bộ", "Enable local auto-backup"),
            subtitle = tr("Lưu bản sao lưu từ điển & macro vào bộ nhớ riêng của ứng dụng", "Save dictionary & macro backup to app internal storage"),
            checked = prefs.autoBackupEnabled
        ) { prefs.autoBackupEnabled = it }

        val autoFile = java.io.File(filesDir, "auto_backup.json")
        addActionItem(
            title = tr("Sao lưu nhanh ngay bây giờ", "Back up now"),
            subtitle = if (autoFile.exists()) tr("Đã có bản sao lưu nội bộ", "Local auto-backup available") else tr("Chưa có bản sao lưu nội bộ", "No local auto-backup yet")
        ) {
            try {
                autoFile.writeText(buildBackupJson().toString(2))
                prefs.lastAutoBackupMs = System.currentTimeMillis()
                Toast.makeText(this, tr("Đã sao lưu nội bộ thành công", "Local auto-backup saved"), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.BACKUP_RESTORE)
            } catch (e: Exception) {
                Toast.makeText(this, tr("Lỗi sao lưu: ${e.message}", "Backup error: ${e.message}"), Toast.LENGTH_SHORT).show()
            }
        }

        if (autoFile.exists()) {
            addActionItem(
                title = tr("Khôi phục từ bản sao lưu nội bộ", "Restore from local auto-backup"),
                subtitle = tr("Nạp lại dữ liệu từ lần sao lưu tự động gần nhất", "Restore data from the latest local auto-backup")
            ) {
                try {
                    applyBackupJson(org.json.JSONObject(autoFile.readText()), replace = false)
                    Toast.makeText(this, tr("Đã khôi phục dữ liệu thành công", "Data restored successfully"), Toast.LENGTH_SHORT).show()
                } catch (e: Exception) {
                    Toast.makeText(this, tr("Lỗi khôi phục: ${e.message}", "Restore error: ${e.message}"), Toast.LENGTH_SHORT).show()
                }
            }
        }

        addSectionHeader(tr("Lưu ý", "Note"))
        addActionItem(
            title = "Gboard learned data",
            subtitle = tr(
                "Android không cho app khác đọc dữ liệu học riêng của Gboard. Bạn có thể dùng Export/Import của vnchFlex để chuyển máy.",
                "Android does not allow other apps to read Gboard's private learned data. Use vnchFlex Export/Import to migrate between devices."
            )
        ) {}
    }

    private fun exportBackup() {
        try {
            val json = buildBackupJson().toString(2)
            pendingExportJson = json
            exportBackupLauncher.launch("vnchflex-backup.json")
        } catch (e: Exception) {
            Toast.makeText(this, tr("Không thể tạo backup: ${e.message}", "Failed to create backup: ${e.message}"), Toast.LENGTH_LONG).show()
        }
    }

    private fun confirmAndPickImport() {
        AlertDialog.Builder(this)
            .setTitle(tr("Nhập dữ liệu", "Import data"))
            .setMessage(tr("Bạn muốn gộp vào dữ liệu hiện tại hay thay thế hoàn toàn?", "Merge with existing data or replace completely?"))
            .setPositiveButton(tr("Gộp", "Merge")) { _, _ ->
                pendingImportReplace = false
                importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
            }
            .setNeutralButton(tr("Hủy", "Cancel"), null)
            .setNegativeButton(tr("Thay thế", "Replace")) { _, _ ->
                AlertDialog.Builder(this)
                    .setTitle(tr("Thay thế toàn bộ?", "Replace all?"))
                    .setMessage(tr("Dữ liệu đã học/từ điển/macro/cài đặt tương ứng trong backup sẽ thay thế dữ liệu hiện tại.", "Existing learned data, dictionary, macros, and settings will be replaced."))
                    .setPositiveButton(tr("Thay thế", "Replace")) { _, _ ->
                        pendingImportReplace = true
                        importBackupLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                    }
                    .setNegativeButton(tr("Hủy", "Cancel"), null)
                    .show()
            }
            .show()
    }

    private var pendingImportReplace: Boolean = false

    private fun buildBackupJson(): JSONObject {
        val root = JSONObject()
        root.put("format", "vnchflex-backup")
        root.put("version", 1)
        root.put("exportedAt", System.currentTimeMillis())

        // Settings
        val settingsObj = JSONObject()
        val sp = getSharedPreferences(KeyboardPreferences.PREFS_NAME, MODE_PRIVATE)
        for ((k, v) in sp.all) {
            when (v) {
                is Boolean -> settingsObj.put(k, v)
                is Int -> settingsObj.put(k, v)
                is Long -> settingsObj.put(k, v)
                is Float -> settingsObj.put(k, v.toDouble())
                is String -> settingsObj.put(k, v)
                is Set<*> -> {
                    val arr = JSONArray()
                    v.filterIsInstance<String>().forEach { arr.put(it) }
                    settingsObj.put(k, JSONObject().put("__type", "string_set").put("values", arr))
                }
            }
        }
        root.put("settings", settingsObj)

        // Macros (full format)
        root.put("macros", JSONArray(macroStore.exportBackupJson()))

        // Personal dictionary + learned data
        root.put("dictionary", dictStore.exportBackupJson())
        return root
    }

    private fun writeBackupToUri(uri: Uri, json: String) {
        try {
            contentResolver.openOutputStream(uri)?.use { os ->
                os.writer(Charsets.UTF_8).use { it.write(json) }
            } ?: throw IllegalStateException(tr("Không mở được file để ghi", "Cannot open file for writing"))
            Toast.makeText(this, tr("Đã xuất backup", "Backup exported"), Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(this, tr("Lỗi xuất backup: ${e.message}", "Backup export error: ${e.message}"), Toast.LENGTH_LONG).show()
        }
    }

    private fun readBackupFromUri(uri: Uri) {
        try {
            val raw = contentResolver.openInputStream(uri)?.use { ins ->
                ins.bufferedReader(Charsets.UTF_8).readText()
            } ?: throw IllegalStateException(tr("Không đọc được file", "Cannot read file"))
            val root = JSONObject(raw)
            val replace = pendingImportReplace
            val summary = applyBackupJson(root, replace)
            Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
            navigateTo(Screen.BACKUP_RESTORE)
        } catch (e: Exception) {
            Toast.makeText(this, tr("Lỗi nhập backup: ${e.message}", "Backup import error: ${e.message}"), Toast.LENGTH_LONG).show()
        }
    }

    private fun applyBackupJson(root: JSONObject, replace: Boolean): String {
        var macrosCount = 0
        var dictCount = 0
        var settingsCount = 0

        val settingsObj = root.optJSONObject("settings")
        if (settingsObj != null) {
            val sp = getSharedPreferences(KeyboardPreferences.PREFS_NAME, MODE_PRIVATE)
            val editor = sp.edit()
            if (replace) editor.clear()
            val keys = settingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = settingsObj.opt(k)
                when (v) {
                    is Boolean -> editor.putBoolean(k, v)
                    is Int -> editor.putInt(k, v)
                    is Long -> editor.putLong(k, v)
                    is Double -> editor.putFloat(k, v.toFloat())
                    is String -> editor.putString(k, v)
                    is JSONObject -> {
                        if (v.optString("__type") == "string_set") {
                            val arr = v.optJSONArray("values") ?: JSONArray()
                            val set = mutableSetOf<String>()
                            for (i in 0 until arr.length()) set.add(arr.optString(i))
                            editor.putStringSet(k, set)
                        }
                    }
                }
                settingsCount++
            }
            editor.apply()
        }

        val macrosAny = root.opt("macros")
        if (macrosAny is JSONArray) {
            macrosCount = macroStore.importJson(macrosAny.toString(), replace)
        } else if (macrosAny is JSONObject) {
            macrosCount = macroStore.importJson(macrosAny.toString(), replace)
        }

        val dictObj = root.optJSONObject("dictionary")
        if (dictObj != null) {
            dictCount = dictStore.importBackupJson(dictObj, replace)
        }

        return tr(
            "Đã nhập backup (${if (replace) "thay thế" else "gộp"}): $settingsCount cài đặt, $macrosCount macro, $dictCount mục từ điển/học.",
            "Imported backup (${if (replace) "replaced" else "merged"}): $settingsCount settings, $macrosCount macros, $dictCount dictionary/learned items."
        )
    }

    // ==================== 9. ADVANCED ====================
    private fun renderAdvancedScreen() {
        toolbarTitle.text = tr("Nâng cao (Advanced)", "Advanced")

        addSectionHeader(tr("Quyền riêng tư & Dữ liệu", "Privacy & Data"))
        addActionItem(
            title = tr("Xóa các từ và dữ liệu đã học", "Clear learned words and data"),
            subtitle = tr("Xóa toàn bộ bộ nhớ từ đã học cục bộ", "Clear all locally learned word history")
        ) {
            dictStore.clearLearnedWords()
            Toast.makeText(this, tr("Đã xóa toàn bộ từ đã học", "Cleared all learned words"), Toast.LENGTH_SHORT).show()
        }

        addActionItem(
            title = tr("Trình kiểm tra chánh tả hệ thống (Spell Checker)", "System Spell Checker"),
            subtitle = tr("Mở cài đặt Android để chuyển Spell Checker sang vnchFlex (tránh hệ thống tự đổi hóa → hoá)", "Open Android settings to switch Spell Checker to vnchFlex")
        ) {
            val intent = android.content.Intent("android.settings.SPELL_CHECKER_SETTINGS")
            runCatching { startActivity(intent) }.onFailure {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
            }
        }

        addSectionHeader(tr("Mô hình AI sửa dấu Tiếng Việt (.onnx)", "Vietnamese AI Diacritic Model (.onnx)"))
        val customModelFile = java.io.File(filesDir, "models/vi_corrector.onnx")
        val modelStatus = if (customModelFile.exists()) {
            String.format(tr("Đang dùng model tùy chỉnh (%.2f MB)", "Using custom model (%.2f MB)"), customModelFile.length() / (1024f * 1024f))
        } else {
            tr("Đang dùng model mặc định tích hợp sẵn", "Using built-in default model")
        }
        addActionItem(
            title = tr("Nạp file .onnx từ bộ nhớ điện thoại", "Load .onnx file from storage"),
            subtitle = modelStatus
        ) {
            importOnnxModelLauncher.launch(arrayOf("application/octet-stream", "*/*"))
        }
        if (customModelFile.exists()) {
            addActionItem(
                title = tr("Khôi phục model .onnx mặc định", "Restore default .onnx model"),
                subtitle = tr("Xóa model tùy chỉnh và dùng lại model gốc trong APK", "Delete custom model and revert to built-in APK model")
            ) {
                customModelFile.delete()
                Toast.makeText(this, tr("Đã khôi phục model mặc định", "Restored default model"), Toast.LENGTH_SHORT).show()
                navigateTo(Screen.ADVANCED)
            }
        }
    }

    // ==================== 10. ABOUT ====================
    private fun renderAboutScreen() {
        toolbarTitle.text = tr("Giới thiệu vnchFlex", "About vnchFlex")

        addSectionHeader(tr("Thông tin ứng dụng", "App Information"))
        addActionItem(
            title = "vnchFlex Keyboard v${runCatching { packageManager.getPackageInfo(packageName, 0).versionName }.getOrNull() ?: "1.6.0"}",
            subtitle = tr(
                "Giao diện và cài đặt chuẩn Gboard • Tích hợp Telex Bỏ dấu tự do & Bảng gõ tắt Macro phong cách vnchKey • 100% Offline",
                "Gboard-style UI • Free-order Telex & vnchKey Macros • 100% Offline"
            )
        ) {}
    }

    // ==================== UI BUILDER HELPERS ====================
    private fun addSectionHeader(title: String) {
        val tv = TextView(this).apply {
            text = title.uppercase()
            textSize = 11.5f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.parseColor("#FF1A73E8"))
            setPadding(40, 36, 40, 12)
        }
        container.addView(tv)
    }

    private fun addNavRow(title: String, subtitle: String, target: Screen) {
        addActionItem(title, subtitle) { navigateTo(target) }
    }

    private fun addActionItem(title: String, subtitle: String, onClick: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(40, 28, 40, 28)
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
        val tvTitle = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.parseColor("#FF202124"))
        }
        val tvSub = TextView(this).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#FF5F6368"))
            setPadding(0, 4, 0, 0)
        }
        row.addView(tvTitle)
        row.addView(tvSub)
        container.addView(row)
        addDivider()
    }

    private fun addSwitchItem(
        title: String,
        subtitle: String,
        checked: Boolean,
        onChanged: (Boolean) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(40, 24, 32, 24)
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTitle = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(Color.parseColor("#FF202124"))
        }
        val tvSub = TextView(this).apply {
            text = subtitle
            textSize = 13f
            setTextColor(Color.parseColor("#FF5F6368"))
            setPadding(0, 4, 0, 0)
        }
        textCol.addView(tvTitle)
        textCol.addView(tvSub)

        val sw = Switch(this).apply {
            isChecked = checked
            setOnCheckedChangeListener { _, isChecked -> onChanged(isChecked) }
        }
        row.setOnClickListener { sw.isChecked = !sw.isChecked }
        row.addView(textCol)
        row.addView(sw)
        container.addView(row)
        addDivider()
    }

    private fun addSingleChoiceItem(
        title: String,
        currentValue: String,
        options: List<Pair<String, String>>,
        selectedKey: String,
        onSelected: (String) -> Unit
    ) {
        addActionItem(title, currentValue) {
            val labels = options.map { it.first }.toTypedArray()
            val checkedIdx = options.indexOfFirst { it.second == selectedKey }.coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle(title)
                .setSingleChoiceItems(labels, checkedIdx) { dialog, which ->
                    onSelected(options[which].second)
                    dialog.dismiss()
                }
                .setNegativeButton(tr("Hủy", "Cancel"), null)
                .show()
        }
    }

    private fun addSliderItem(
        title: String,
        unit: String,
        min: Int,
        max: Int,
        current: Int,
        onChanged: (Int) -> Unit
    ) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(40, 24, 40, 24)
        }
        val tvTitle = TextView(this).apply {
            text = "$title: $current$unit"
            textSize = 15f
            setTextColor(Color.parseColor("#FF202124"))
        }
        val seek = SeekBar(this).apply {
            this.max = max - min
            progress = (current - min).coerceIn(0, max - min)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                    val value = min + progress
                    tvTitle.text = "$title: $value$unit"
                    onChanged(value)
                }
                override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                override fun onStopTrackingTouch(seekBar: SeekBar?) {}
            })
        }
        row.addView(tvTitle)
        row.addView(seek)
        container.addView(row)
        addDivider()
    }

    private fun addDivider() {
        val div = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
            setBackgroundColor(Color.parseColor("#FFE8EAED"))
        }
        container.addView(div)
    }

    private fun showCorpusPasteDialog() {
        val etCorpus = EditText(this).apply {
            hint = tr("Dán đoạn văn bản Tiếng Việt hoặc Tiếng Anh vào đây...", "Paste Vietnamese or English text here...")
            minLines = 6
            maxLines = 12
            gravity = Gravity.TOP or Gravity.START
        }
        val containerBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(etCorpus)
        }
        AlertDialog.Builder(this)
            .setTitle(tr("Học phong cách gõ từ văn bản", "Learn typing style from text"))
            .setMessage(tr("Dữ liệu chỉ được xử lý và lưu 100% offline trên thiết bị của bạn.", "Data is processed and stored 100% offline on your device."))
            .setView(containerBox)
            .setPositiveButton(tr("Học ngay", "Learn now")) { _, _ ->
                processCorpusText(etCorpus.text.toString())
            }
            .setNegativeButton(tr("Hủy", "Cancel"), null)
            .show()
    }

    private fun processCorpusText(rawText: String) {
        if (rawText.isBlank()) {
            Toast.makeText(this, tr("Văn bản trống, chưa có gì để học", "Text is empty, nothing to learn"), Toast.LENGTH_SHORT).show()
            return
        }
        Thread {
            val engine = com.vnchflex.vietkeyboard.suggestion.SuggestionEngine(this)
            val count = engine.learnFromCorpus(rawText)
            runOnUiThread {
                Toast.makeText(
                    this,
                    tr("Đã học xong $count từ và cập nhật gợi ý ngữ cảnh Trigram!", "Learned $count words and updated Trigram context suggestions!"),
                    Toast.LENGTH_LONG
                ).show()
            }
        }.start()
    }
}
