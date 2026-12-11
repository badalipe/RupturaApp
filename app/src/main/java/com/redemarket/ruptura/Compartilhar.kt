package com.redemarket.ruptura

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import java.io.File

/** Compartilhamento do arquivo gerado (D6): o app gera e abre a folha
 *  de compartilhamento do Android — WhatsApp, e-mail, Drive. Nada é
 *  enviado sozinho; o envio continua sendo um gesto do gerente. */
object Compartilhar {

    fun compartilharPlanilha(context: Context, arquivo: File) {
        val uri = FileProvider.getUriForFile(
            context, "${context.applicationContext.packageName}.fileprovider", arquivo
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, arquivo.name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(
            Intent.createChooser(intent, "Compartilhar planilha")
        )
    }
}
