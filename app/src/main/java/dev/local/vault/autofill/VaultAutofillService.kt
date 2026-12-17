package dev.local.vault.autofill

import android.app.PendingIntent
import android.content.Intent
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import dev.local.vault.VaultApp
import dev.local.vault.data.VaultState
import dev.local.vault.repo

class VaultAutofillService : AutofillService() {

    override fun onFillRequest(request: FillRequest, cancel: CancellationSignal, callback: FillCallback) {
        val p = StructureParser.parse(request.fillContexts.last().structure)
        if (p.pkg == packageName || (p.username == null && p.password == null)) {
            callback.onSuccess(null); return
        }
        val repo = applicationContext.repo
        val response = when (val s = repo.state) {
            is VaultState.Unlocked -> Fill.unlockedResponse(this, p, s.data.logins, request.id).also { (application as VaultApp).scheduleLock() }
            VaultState.Locked -> Fill.lockedResponse(this, p, request.id)
            VaultState.NotSetUp -> null
        }
        callback.onSuccess(response)
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val p = StructureParser.parse(request.fillContexts.last().structure)
        if (p.passwordValue.isNullOrEmpty()) {
            callback.onSuccess(); return
        }
        val repo = applicationContext.repo
        val u = repo.unlocked
        if (u != null) {
            // The system's "Save to Vault?" prompt was the confirmation.
            Fill.fromSave(this, p, u.data.logins)?.let(repo::upsertLogin)
            callback.onSuccess()
        } else {
            // Locked: hold it in memory and ask for the fingerprint first.
            Fill.pendingSave = p
            val pi = PendingIntent.getActivity(
                this, 3, Intent(this, AutofillAuthActivity::class.java).putExtra(Fill.EXTRA_MODE, Fill.MODE_SAVE),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
            )
            callback.onSuccess(pi.intentSender)
        }
    }
}
