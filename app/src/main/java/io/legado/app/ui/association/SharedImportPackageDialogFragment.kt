package io.legado.app.ui.association

import android.app.Dialog
import android.content.DialogInterface
import android.os.Bundle
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.activityViewModels
import androidx.fragment.app.viewModels
import io.legado.app.R
import io.legado.app.help.config.AppConfig
import io.legado.app.lib.dialogs.AndroidAlertBuilder
import io.legado.app.lib.theme.EInkRender
import io.legado.app.utils.applyTint

/** Restorable confirmation: arguments contain paths/short metadata, never the archive or script. */
class SharedImportPackageDialogFragment : DialogFragment() {
    private val model by viewModels<SharedImportPackageViewModel>()
    private val input by activityViewModels<SharedImportViewModel>()
    private val preview: SharedImportPreview
        get() = requireArguments().let {
            SharedImportPreview(SharedImportType.valueOf(requireNotNull(it.getString("type"))),
                requireNotNull(it.getString("source")), it.getString("name").orEmpty(),
                it.getInt("count", 1), it.getString("summary").orEmpty())
        }
    private val options = mutableListOf<CheckBox>()
    private var statusText: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Observe once per Fragment. A recreated dialog must not remain captured by LiveData.
        model.phase.observe(this) { renderCurrentPhase() }
        model.message.observe(this) { renderCurrentPhase() }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        options.clear()
        val value = preview
        val context = requireContext()
        val padding = (24 * resources.displayMetrics.density).toInt()
        val content = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, 0, padding, 0)
        }
        statusText = TextView(context).also { status ->
            status.text = listOf(value.displayName, value.summary,
                getString(R.string.shared_package_count, value.itemCount),
                getString(description(value.type))).filter { it.isNotBlank() }.joinToString("\n\n")
            content.addView(status)
        }
        if (value.type == SharedImportType.APPLICATION_THEME) {
            val labels = intArrayOf(R.string.shared_package_day_theme, R.string.shared_package_night_theme,
                R.string.shared_package_day_topbar, R.string.shared_package_night_topbar,
                R.string.shared_package_day_bottom, R.string.shared_package_night_bottom,
                R.string.shared_package_day_cover, R.string.shared_package_night_cover)
            labels.forEachIndexed { index, label ->
                val checkbox = CheckBox(context).apply {
                    setText(label)
                    minHeight = (48 * resources.displayMetrics.density).toInt()
                    isChecked = model.selected(index)
                    setOnCheckedChangeListener { _, checked ->
                        model.select(index, checked)
                        renderCurrentPhase()
                    }
                }
                options += checkbox
                content.addView(checkbox)
            }
        }
        if (value.type == SharedImportType.READING_THEME_PACKAGE) {
            content.addView(TextView(context).apply {
                setText(R.string.shared_package_reading_compatibility)
                setPadding(0, padding / 2, 0, 0)
            })
        }
        val scroll = ScrollView(context).apply { addView(content) }
        // SharedImportActivity uses the app's AppCompat theme, including custom/e-ink themes.
        return AndroidAlertBuilder(context).apply {
            setTitle(title(value.type))
            setCustomView(scroll)
            positiveButton(R.string.shared_package_import)
            negativeButton(android.R.string.cancel)
        }.build()
    }

    override fun onStart() {
        super.onStart()
        val alert = (dialog as? AlertDialog)?.applyTint() ?: return
        if (AppConfig.isEInkMode) {
            alert.window?.setBackgroundDrawableResource(R.drawable.bg_eink_border_dialog)
        }
        EInkRender.applyRootLayer(alert.window?.findViewById(android.R.id.content))
        alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            if (model.phase.value == "confirm") model.confirm(preview, input) else if (model.phase.value != "running") dismiss()
        }
        renderCurrentPhase()
    }

    private fun renderCurrentPhase() {
        val alert = dialog as? AlertDialog ?: return
        updatePhase(alert, model.phase.value.orEmpty())
    }

    private fun updatePhase(alert: AlertDialog, phase: String) {
        isCancelable = phase != "running"
        options.forEach { it.isEnabled = phase == "confirm" }
        val positive = alert.getButton(AlertDialog.BUTTON_POSITIVE)
        // AndroidAlertBuilder places a lone cancel action in the neutral (left-hand) slot.
        val negative = alert.getButton(AlertDialog.BUTTON_NEUTRAL)
        when (phase) {
            "confirm" -> positive?.isEnabled = preview.type != SharedImportType.APPLICATION_THEME || model.hasSelection()
            "running" -> {
                positive?.isEnabled = false
                negative?.visibility = View.GONE
                alert.setTitle(R.string.shared_package_importing)
            }
            else -> {
                positive?.isEnabled = true
                positive?.setText(android.R.string.ok)
                negative?.visibility = View.GONE
                alert.setTitle(if (phase == "done") R.string.shared_package_success else R.string.error)
                statusText?.text = model.message.value
                options.forEach { it.visibility = View.GONE }
            }
        }
    }

    override fun onDestroyView() {
        options.forEach { it.setOnCheckedChangeListener(null) }
        options.clear()
        statusText = null
        super.onDestroyView()
    }

    override fun onDismiss(dialog: DialogInterface) {
        super.onDismiss(dialog)
        if (activity?.isChangingConfigurations != true && model.phase.value != "running") activity?.finish()
    }

    private fun title(type: SharedImportType) = when (type) {
        SharedImportType.APPLICATION_THEME -> R.string.shared_package_application_title
        SharedImportType.READING_THEME_PACKAGE -> R.string.shared_package_reading_title
        SharedImportType.BUBBLE_PACKAGE -> R.string.shared_package_bubble_title
        else -> R.string.shared_package_unknown
    }

    private fun description(type: SharedImportType) = when (type) {
        SharedImportType.APPLICATION_THEME -> R.string.shared_package_application_description
        SharedImportType.READING_THEME_PACKAGE -> R.string.shared_package_reading_description
        else -> R.string.shared_package_description
    }

    companion object {
        internal fun newInstance(preview: SharedImportPreview) = SharedImportPackageDialogFragment().apply {
            arguments = Bundle().apply {
                putString("type", preview.type.name)
                putString("source", preview.source)
                putString("name", preview.displayName)
                putInt("count", preview.itemCount)
                putString("summary", preview.summary)
            }
        }
    }
}

/** Byte copy and Restore preparation can be cancelled before any import confirmation. */
class SharedImportLoadingDialogFragment : DialogFragment() {
    private val model by activityViewModels<SharedImportViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        model.progress.observe(this) { (dialog as? AlertDialog)?.setMessage(it) }
    }

    override fun onCreateDialog(savedInstanceState: Bundle?): Dialog {
        isCancelable = false
        return AndroidAlertBuilder(requireContext()).apply {
            setTitle(R.string.shared_package_preparing)
            setMessage(model.progress.value ?: getString(R.string.shared_package_checking))
            negativeButton(android.R.string.cancel)
        }.build()
    }

    override fun onStart() {
        super.onStart()
        val alert = (dialog as? AlertDialog)?.applyTint() ?: return
        if (AppConfig.isEInkMode) {
            alert.window?.setBackgroundDrawableResource(R.drawable.bg_eink_border_dialog)
        }
        EInkRender.applyRootLayer(alert.window?.findViewById(android.R.id.content))
        alert.getButton(AlertDialog.BUTTON_NEUTRAL)?.setOnClickListener {
            it.isEnabled = false
            model.cancelInput()
        }
    }
}
