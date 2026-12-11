package com.redemarket.ruptura

import android.content.Context
import androidx.appcompat.app.AlertDialog

/** Diálogo de escolha de status (RF07/D3), usado na Lista e na Revisão.
 *  O último status usado aparece como primeira opção ("Último usado: X")
 *  — é o atalho para repetir o status sem rolar a lista de 14. */
object Dialogos {

    fun mostrarDialogoStatus(
        context: Context,
        item: ItemRuptura,
        ultimoStatus: String?,
        onEscolhido: (String) -> Unit
    ) {
        val opcoes = ArrayList<String>()
        val valores = ArrayList<String>()
        if (!ultimoStatus.isNullOrBlank() && ultimoStatus != item.status) {
            opcoes.add("Último usado: $ultimoStatus")
            valores.add(ultimoStatus)
        }
        Lojas.STATUS.forEach { s ->
            opcoes.add(s)
            valores.add(s)
        }
        val atual = valores.indexOf(item.status).coerceAtLeast(-1)
        AlertDialog.Builder(context)
            .setTitle(item.descricao)
            .setSingleChoiceItems(opcoes.toTypedArray(), atual) { dialog, qual ->
                onEscolhido(valores[qual])
                dialog.dismiss()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }
}
