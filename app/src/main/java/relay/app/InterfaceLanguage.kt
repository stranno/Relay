package relay.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.res.Configuration
import java.util.Locale

internal object InterfaceLanguage {
    private const val KEY = "interfaceLanguage"
    fun wrap(base: Context): Context {
        val tag = base.getSharedPreferences("playback",0).getString(KEY,"en") ?: "en"
        if(tag == "system") return base
        return base.createConfigurationContext(Configuration().apply { setLocale(Locale.forLanguageTag(tag)) })
    }

    fun choose(host: Activity) {
        val prefs = host.getSharedPreferences("playback",0)
        val tags = listOf("en","es","system")
        AlertDialog.Builder(host).setTitle(R.string.interface_language)
            .setSingleChoiceItems(arrayOf("English","Español (preview)",host.getString(R.string.system_language)),
                tags.indexOf(prefs.getString(KEY,"en"))) { dialog,index ->
                prefs.edit().putString(KEY,tags[index]).apply()
                dialog.dismiss()
                host.recreate()
            }.show()
    }
}
