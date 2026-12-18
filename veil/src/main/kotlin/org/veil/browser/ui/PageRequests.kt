package org.veil.browser.ui

import android.app.Dialog
import android.content.Intent
import android.net.Uri
import android.text.format.Formatter
import android.widget.LinearLayout
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.i2pandroid.design.Icons
import org.i2pandroid.design.Tone
import org.i2pandroid.design.Type
import org.mozilla.geckoview.AllowOrDeny
import org.mozilla.geckoview.GeckoSession.PromptDelegate
import org.veil.browser.MainActivity
import org.veil.browser.engine.AddressPolicy
import org.veil.browser.engine.Browser
import org.veil.browser.engine.PageRequest

/** Shows requests from pages (alerts, sign-ins, uploads, downloads) one at a time. */
class PageRequests(private val activity: MainActivity) {
    private var showing: Dialog? = null
    private var upload: PageRequest.Upload? = null
    private val scope: CoroutineScope = MainScope()
    private val ui get() = activity.ui
    private val p get() = activity.palette

    fun showNext() {
        if (showing?.isShowing == true || upload != null) return
        val request = Browser.requests.firstOrNull() ?: return
        val site = AddressPolicy.host(request.tab.url).ifEmpty { "This page" }
        fun done() = Browser.answer(request)
        showing = when (request) {
            is PageRequest.Alert -> simple(site, request.prompt.message.orEmpty(), "OK", null,
                { request.result.complete(request.prompt.dismiss()); done() }, { request.result.complete(request.prompt.dismiss()); done() })
            is PageRequest.Confirm -> simple(site, request.prompt.message.orEmpty(), "OK", "Cancel",
                { request.result.complete(request.prompt.confirm(PromptDelegate.ButtonPrompt.Type.POSITIVE)); done() },
                { request.result.complete(request.prompt.confirm(PromptDelegate.ButtonPrompt.Type.NEGATIVE)); done() })
            is PageRequest.Leave -> simple("Leave page?", "Changes you made may not be saved.", "Leave", "Stay",
                { request.result.complete(request.prompt.confirm(AllowOrDeny.ALLOW)); done() },
                { request.result.complete(request.prompt.confirm(AllowOrDeny.DENY)); done() })
            is PageRequest.Resubmit -> simple("Resend form?", "The page will send the information you entered again.", "Resend", "Cancel",
                { request.result.complete(request.prompt.confirm(AllowOrDeny.ALLOW)); done() },
                { request.result.complete(request.prompt.confirm(AllowOrDeny.DENY)); done() })
            is PageRequest.Input -> {
                var value = request.prompt.defaultValue.orEmpty()
                form(site, request.prompt.message.orEmpty(), { request.result.complete(request.prompt.confirm(value)); done() },
                    { request.result.complete(request.prompt.dismiss()); done() }) {
                    addView(ui.field("Answer", value) { value = it })
                }
            }
            is PageRequest.Login -> {
                var user = ""
                var pass = ""
                form("Sign in to $site", (request.prompt.message ?: "") + "\n\nVeil never saves passwords.",
                    { request.result.complete(request.prompt.confirm(user, pass)); done() },
                    { request.result.complete(request.prompt.dismiss()); done() }) {
                    addView(ui.field("User name", "") { user = it })
                    addView(ui.field("Password", "", password = true) { pass = it })
                }
            }
            is PageRequest.Choice -> choice(request, ::done)
            is PageRequest.Upload -> simple("Upload a file?", "$site wants a file from this device. Only the file you choose is shared with the site.", "Choose file", "Cancel", {
                upload = request
                val mime = request.prompt.mimeTypes?.firstOrNull()?.takeIf { it.contains('/') } ?: "*/*"
                val intent = Intent(Intent.ACTION_GET_CONTENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE)
                    .putExtra(Intent.EXTRA_ALLOW_MULTIPLE, request.prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE)
                try {
                    @Suppress("DEPRECATION")
                    activity.startActivityForResult(Intent.createChooser(intent, "Choose file"), REQUEST_UPLOAD)
                } catch (e: Exception) {
                    upload = null
                    request.result.complete(request.prompt.dismiss())
                    done()
                }
            }, { request.result.complete(request.prompt.dismiss()); done() })
            is PageRequest.Download -> {
                val size = if (request.size > 0) " (" + Formatter.formatShortFileSize(activity, request.size) + ")" else ""
                simple("Download file?", "${request.name}$size from $site will be saved to Downloads/Veil. Files from unknown sites can be harmful.", "Download", "Cancel", {
                    done()
                    scope.launch {
                        val message = try {
                            "Saved " + withContext(Dispatchers.IO) { Browser.save(activity, request) }
                        } catch (e: Exception) {
                            "Download failed"
                        }
                        activity.notice(message)
                    }
                }, {
                    try {
                        request.response.body?.close()
                    } catch (_: Exception) {
                    }
                    done()
                })
            }
        }
    }

    /** Completes a pending upload with the files the user picked. */
    fun uploadResult(data: Intent?) {
        val request = upload ?: return
        upload = null
        val uris = buildList<Uri> {
            data?.clipData?.let { clip -> for (i in 0 until clip.itemCount) add(clip.getItemAt(i).uri) }
            if (isEmpty()) data?.data?.let { add(it) }
        }
        request.result.complete(
            when {
                uris.isEmpty() -> request.prompt.dismiss()
                request.prompt.type == PromptDelegate.FilePrompt.Type.MULTIPLE -> request.prompt.confirm(activity, uris.toTypedArray())
                else -> request.prompt.confirm(activity, uris.first())
            },
        )
        Browser.answer(request)
    }

    private fun simple(title: String, text: String, confirm: String, dismiss: String?, onConfirm: () -> Unit, onDismiss: () -> Unit): Dialog {
        var answered = false
        val dialog = activity.dialog { d ->
            addView(ui.text(title, Type.Heading))
            if (text.isNotBlank()) addView(ui.text(text.take(2000), Type.Body, p.muted))
            addView(ui.space(6))
            val ok = ui.primary(confirm) { answered = true; d.dismiss(); onConfirm() }
            addView(if (dismiss != null) ui.equalRow(10, ui.secondary(dismiss, tone = Tone.Neutral) { answered = true; d.dismiss(); onDismiss() }, ok) else ok)
        }
        dialog.setOnDismissListener {
            if (!answered) onDismiss()
            showing = null
            activity.window.decorView.post { showNext() }
        }
        return dialog
    }

    private fun form(title: String, text: String, onConfirm: () -> Unit, onDismiss: () -> Unit, fields: LinearLayout.() -> Unit): Dialog {
        var answered = false
        val dialog = activity.dialog { d ->
            addView(ui.text(title, Type.Heading))
            if (text.isNotBlank()) addView(ui.text(text.take(2000), Type.Body, p.muted))
            fields()
            addView(ui.space(6))
            addView(ui.equalRow(10,
                ui.secondary("Cancel", tone = Tone.Neutral) { answered = true; d.dismiss(); onDismiss() },
                ui.primary("OK") { answered = true; d.dismiss(); onConfirm() },
            ))
        }
        dialog.setOnDismissListener {
            if (!answered) onDismiss()
            showing = null
            activity.window.decorView.post { showNext() }
        }
        return dialog
    }

    private fun choice(request: PageRequest.Choice, done: () -> Unit): Dialog {
        val prompt = request.prompt
        val multiple = prompt.type == PromptDelegate.ChoicePrompt.Type.MULTIPLE
        val flat = flatten(prompt.choices).filter { !it.separator }
        val selected = flat.filter { it.selected }.map { it.id }.toMutableSet()
        var answered = false
        val dialog = activity.dialog { d ->
            prompt.message?.takeIf { it.isNotBlank() }?.let { addView(ui.text(it, Type.Heading)) }
            val list = ui.column {
                for (c in flat) {
                    val row = ui.settingRow(c.label, trailing = if (c.id in selected) ui.icon(Icons.Check, p.accent, 20) else null)
                    row.alpha = if (c.disabled) 0.4f else 1f
                    if (!c.disabled) ui.clickable(row, {
                        if (multiple) {
                            if (!selected.remove(c.id)) selected.add(c.id)
                            (row.getChildAt(row.childCount - 1) as? android.view.View)?.alpha = if (c.id in selected) 1f else 0f
                        } else {
                            answered = true
                            d.dismiss()
                            request.result.complete(prompt.confirm(c))
                            done()
                        }
                    }, radius = 14)
                    addView(row)
                }
            }
            addView(android.widget.ScrollView(activity).apply { addView(list) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, minOf(ui.dp(420), ui.dp(64) * flat.size)))
            if (multiple) addView(ui.primary("Done") {
                answered = true
                d.dismiss()
                request.result.complete(prompt.confirm(flat.filter { it.id in selected }.toTypedArray()))
                done()
            })
        }
        dialog.setOnDismissListener {
            if (!answered) { request.result.complete(prompt.dismiss()); done() }
            showing = null
            activity.window.decorView.post { showNext() }
        }
        return dialog
    }

    private fun flatten(choices: Array<PromptDelegate.ChoicePrompt.Choice>): List<PromptDelegate.ChoicePrompt.Choice> =
        choices.flatMap { choice -> choice.items?.let { flatten(it) } ?: listOf(choice) }

    companion object {
        const val REQUEST_UPLOAD = 11
    }
}
