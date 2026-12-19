package wegisk

import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.content.FileProvider
import java.io.File

abstract class Panel(private val watch: Boolean) : ComponentActivity() {
    private val scroll by lazy { ScrollView(this) }
    private val column by lazy { LinearLayout(this).apply { orientation = LinearLayout.VERTICAL } }
    private val side get() = if (watch) (resources.displayMetrics.widthPixels * 0.125).toInt() else dp(21)
    private fun dp(n: Int) = (resources.displayMetrics.density * n).toInt()
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        scroll.addView(column)
        scroll.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            val pad = if (watch) side + dp(9) else dp(20)
            v.setPadding(side + bars.left, pad + bars.top, side + bars.right, pad + bars.bottom)
            insets
        }
        scroll.clipToPadding = false
        setContentView(scroll)
    }
    fun reset(top: Boolean = true) {
        column.removeAllViews()
        if (top) scroll.scrollTo(0, 0)
    }
    private fun add(v: View) {
        column.addView(v, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(if (watch) 5 else 9) })
    }
    fun text(value: String, heading: Boolean = false, accent: Boolean = false) {
        add(TextView(this).apply {
            text = value
            textSize = if (heading) (if (watch) 18f else 26f) else (if (watch) 13f else 16f)
            if (heading || accent) typeface = Typeface.DEFAULT_BOLD
            setTextColor(if (accent) 0xff69e8c3.toInt() else if (heading) -1 else 0xffbfd0df.toInt())
            if (watch) gravity = Gravity.CENTER
            if (heading) setPadding(0, dp(6), 0, 0)
        })
    }
    fun action(label: String, primary: Boolean = false, run: () -> Unit) {
        add(Button(this).apply {
            text = label
            isAllCaps = false
            textSize = if (watch) 13f else 16f
            minHeight = dp(if (watch) 48 else 54)
            setPadding(dp(12), dp(9), dp(12), dp(9))
            setTextColor(if (primary) 0xff052a22.toInt() else 0xffe1edff.toInt())
            background = GradientDrawable().apply {
                cornerRadius = dp(if (watch) 30 else 18).toFloat()
                setColor(if (primary) 0xff69e8c3.toInt() else 0xff182531.toInt())
            }
            filterTouchesWhenObscured = true
            setOnClickListener { run() }
        })
    }
    fun notifyUser(value: String) = Toast.makeText(this, value, Toast.LENGTH_LONG).show()

    @Suppress("DEPRECATION")
    fun checkApk(file: File, target: String): String {
        val flags = PackageManager.GET_SIGNING_CERTIFICATES or PackageManager.GET_META_DATA
        val apk = requireNotNull(packageManager.getPackageArchiveInfo(file.path, flags)) { "Not an APK" }
        val local = packageManager.getPackageInfo(packageName, flags)
        require(apk.packageName == packageName && apk.applicationInfo?.metaData?.getString("wegisk.target") == target) { "Wrong Wegisk target" }
        val signer = requireNotNull(local.signingInfo?.apkContentsSigners?.singleOrNull())
        require(apk.signingInfo?.apkContentsSigners?.singleOrNull() == signer) { "Signing key mismatch" }
        require(apk.longVersionCode > local.longVersionCode) { "Not a newer version" }
        return "Wegisk ${apk.versionName} (${apk.longVersionCode})"
    }
    fun installUpdate(file: File) {
        val dir = File(cacheDir, "updates").apply { mkdirs() }
        val apk = File(dir, "next.apk")
        require(file.renameTo(apk)) { "Could not stage update" }
        val uri = FileProvider.getUriForFile(this, "$packageName.updates", apk)
        startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }
}
