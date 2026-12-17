package io.legado.app.utils

import android.text.InputType
import android.text.method.PasswordTransformationMethod
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import com.google.android.material.textfield.TextInputLayout
import io.legado.app.R

/**
 * 保留 Material 的密码切换委托，只让眼睛图标表达当前可见状态。
 * 每次绑定均默认隐藏，明文可见状态不写入配置。
 */
fun TextInputLayout.enablePasswordVisibilityToggle() {
    editText?.transformationMethod = PasswordTransformationMethod.getInstance()
    endIconMode = TextInputLayout.END_ICON_PASSWORD_TOGGLE
    setEndIconDrawable(R.drawable.password_visibility_toggle)
    setEndIconContentDescription(R.string.sensitive_text_visibility_toggle)
    setEndIconMinSize(48.dpToPx())
}

/**
 * 给现有的敏感文本编辑器加眼睛，保留同一个 EditText、ID、文本和原保存/取消监听。
 * 只在明确的密码/令牌入口调用，不改变共用文本弹窗的其它用途。
 */
fun EditText.addPasswordVisibilityToggle() {
    val inputLayout = (parent as? TextInputLayout)
        ?: ((parent as? View)?.parent as? TextInputLayout)
    if (inputLayout != null) {
        inputLayout.enablePasswordVisibilityToggle()
        return
    }
    val parentView = parent as? ViewGroup ?: return
    val index = parentView.indexOfChild(this)
    val originalLayoutParams = layoutParams
    val originalTypeface = typeface
    val start = selectionStart
    val end = selectionEnd
    val wasFocused = hasFocus()
    inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
    typeface = originalTypeface
    val wrapper = TextInputLayout(context).apply {
        isHintEnabled = false
        boxBackgroundMode = TextInputLayout.BOX_BACKGROUND_NONE
    }
    parentView.removeView(this)
    wrapper.addView(this, LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT,
    ))
    parentView.addView(wrapper, index, originalLayoutParams)
    wrapper.enablePasswordVisibilityToggle()
    if (wasFocused) requestFocus()
    if (start >= 0 && end >= 0) {
        val length = text?.length ?: 0
        setSelection(start.coerceIn(0, length), end.coerceIn(0, length))
    }
}
