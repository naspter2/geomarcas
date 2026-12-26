package co.diro.geomarcas

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

const val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
const val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

fun Context.lp(w: Int, h: Int, weight: Float = 0f, l: Int = 0, t: Int = 0, r: Int = 0, b: Int = 0) =
    LinearLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, weight).apply { setMargins(dp(l), dp(t), dp(r), dp(b)) }

fun Context.at(w: Int, h: Int, gravity: Int, m: Int = 0) =
    FrameLayout.LayoutParams(if (w > 0) dp(w) else w, if (h > 0) dp(h) else h, gravity).apply { setMargins(dp(m), dp(m), dp(m), dp(m)) }

fun Context.box(fill: Int, radius: Int, stroke: Int = 0): GradientDrawable = GradientDrawable().apply {
    setColor(getColor(fill)); setCornerRadius(dp(radius).toFloat())
    if (stroke != 0) setStroke(dp(1), getColor(stroke))
}

fun Context.pressable(d: Drawable, radius: Int): Drawable =
    RippleDrawable(ColorStateList.valueOf(getColor(R.color.muted) and 0xFFFFFF or (0x40 shl 24)), d, box(R.color.ink, radius))

fun Context.icon(id: Int, color: Int, size: Int = 20): Drawable =
    getDrawable(id)!!.mutate().apply { setTint(getColor(color)); setBounds(0, 0, dp(size), dp(size)) }

fun Context.text(s: CharSequence, size: Float = 15f, color: Int = R.color.ink, bold: Boolean = false) = TextView(this).apply {
    text = s; textSize = size; setTextColor(getColor(color))
    fontFeatureSettings = "tnum" // cifras del mismo ancho: los números no bailan al actualizarse
    if (bold) typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
}

fun Context.column(vararg v: View) = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; v.forEach(::addView) }
fun Context.row(vararg v: View) = LinearLayout(this).apply { setGravity(Gravity.CENTER_VERTICAL); v.forEach(::addView) }

fun Context.button(label: String, icon: Int, primary: Boolean = false, onClick: () -> Unit) = row().apply {
    val fg = if (primary) R.color.on_accent else R.color.ink
    setGravity(Gravity.CENTER)
    background = pressable(if (primary) box(R.color.accent, 10) else box(R.color.panel, 10, R.color.line), 10)
    minimumHeight = dp(48)
    setPadding(dp(10), 0, dp(12), 0)
    addView(ImageView(this@button).apply { setImageDrawable(icon(icon, fg)) }, lp(20, 20, r = 8))
    addView(text(label, 15f, fg, bold = true).apply { maxLines = 2 })
    contentDescription = label
    isFocusable = true
    setOnClickListener { onClick() }
}

fun Context.iconButton(icon: Int, label: String, color: Int = R.color.ink, onClick: (View) -> Unit) = ImageView(this).apply {
    setImageDrawable(icon(icon, color, 24)); scaleType = ImageView.ScaleType.CENTER
    background = pressable(GradientDrawable(), 24)
    contentDescription = label
    isFocusable = true
    layoutParams = lp(48, 48)
    setOnClickListener { onClick(it) }
}

fun Context.input(hint: String, value: String = "", type: Int = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES, into: EditText = EditText(this)) = into.apply {
    this.hint = hint; inputType = type; setText(value); textSize = 16f
    setTextColor(getColor(R.color.ink)); setHintTextColor(getColor(R.color.muted))
    background = box(R.color.ground, 10); setPadding(dp(14), dp(12), dp(14), dp(12)); minimumHeight = dp(48)
}

/** Etiqueta encima de su campo. */
fun Context.labeled(label: String, field: View, help: String = "") = column(
    text(label, 13f, R.color.muted, bold = true).apply { labelFor = field.also { if (it.id == View.NO_ID) it.id = View.generateViewId() }.id; setPadding(0, 0, 0, dp(6)) }, field
).apply {
    if (help.isNotEmpty()) addView(text(help, 13f, R.color.muted).apply { setPadding(0, dp(4), 0, 0) })
    layoutParams = lp(MATCH, WRAP, t = 16)
}

/** Barra superior de las pantallas secundarias. */
fun Activity.topBar(title: String, vararg actions: View) = row(
    iconButton(R.drawable.ic_volver, "Volver") { onBackPressed() },
    text(title, 19f, bold = true).apply { layoutParams = lp(0, WRAP, 1f, l = 4) }, *actions
).apply { setPadding(dp(4), dp(4), dp(4), dp(4)) }

fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

fun Context.confirm(title: String, message: String, yes: String, onYes: () -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(yes) { _, _ -> onYes() }.setNegativeButton("Cancelar", null).show()
}

fun Context.choose(title: String, options: List<String>, onPick: (Int) -> Unit) {
    AlertDialog.Builder(this).setTitle(title).setItems(options.toTypedArray()) { _, i -> onPick(i) }.show()
}

fun View.hideKeyboard() = (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(windowToken, 0)

/** Color según el error: es la escala de toda la app. */
fun qualityColor(err: Double) = when { err <= 5 -> R.color.good; err <= 10 -> R.color.warn; else -> R.color.bad }
fun qualityWord(err: Double) = when { err <= 5 -> "bueno"; err <= 10 -> "regular"; else -> "malo" }
fun meters(v: Double) = "±" + "%.1f m".format(ES, v)
