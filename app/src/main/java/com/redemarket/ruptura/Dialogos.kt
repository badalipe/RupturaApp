package com.redemarket.ruptura

import android.content.Context
import android.text.InputType
import android.view.WindowManager
import android.widget.EditText
import androidx.appcompat.app.AlertDialog

/** Diálogo de escolha de status (RF07/D3), usado na Lista e na Revisão.
 *  O último status usado aparece como primeira opção ("Último usado: X")
 *  — é o atalho para repetir o status sem rolar a lista de 14.
 *
 *  O status é aplicado ao item aqui dentro (não na tela): AJUSTE DE
 *  ESTOQUE abre em seguida o diálogo da quantidade real contada
 *  (v1.0.7), e cancelar esse diálogo não aplica status nenhum — o item
 *  fica como estava. [onAplicado] só é chamado quando algo foi de fato
 *  aplicado, com o status aplicado (para a tela guardar o "último
 *  usado", salvar o rascunho e redesenhar). Vale igual para o seletor
 *  e para o atalho "Último usado": os dois passam por aqui. */
object Dialogos {

    fun mostrarDialogoStatus(
        context: Context,
        item: ItemRuptura,
        ultimoStatus: String?,
        onAplicado: (String) -> Unit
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
                dialog.dismiss()
                aplicarStatus(context, item, valores[qual], onAplicado)
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private fun aplicarStatus(
        context: Context,
        item: ItemRuptura,
        escolhido: String,
        onAplicado: (String) -> Unit
    ) {
        if (escolhido != Lojas.STATUS_AJUSTE_ESTOQUE) {
            // Trocar de status limpa o valor real: ele só existe junto
            // do AJUSTE DE ESTOQUE.
            item.status = escolhido
            item.estoqueReal = null
            onAplicado(escolhido)
            return
        }
        mostrarDialogoQuantidadeReal(context, item) { valorReal ->
            item.status = escolhido
            item.estoqueReal = valorReal
            onAplicado(escolhido)
        }
    }

    /** Diálogo da quantidade real contada. Pré-preenchido com o valor
     *  atual do item (para corrigir a contagem); Salvar vazio aplica o
     *  status sem valor; Cancelar não chama [onSalvar] e nada muda. */
    private fun mostrarDialogoQuantidadeReal(
        context: Context,
        item: ItemRuptura,
        onSalvar: (String?) -> Unit
    ) {
        val campo = EditText(context).apply {
            hint = "Ex.: 12 ou 12,5"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine()
            setText(formatarEstoque(item.estoqueReal) ?: "")
            setSelection(text.length)
        }
        val pad = (20 * context.resources.displayMetrics.density).toInt()
        campo.setPadding(pad, pad / 2, pad, pad / 2)
        val sistema = formatarEstoque(item.estoque)
        val mensagem = if (sistema != null) {
            "No sistema tem $sistema. Quantas unidades tem de verdade na loja?"
        } else {
            "Quantas unidades tem de verdade na loja?"
        }
        val dialogo = AlertDialog.Builder(context)
            .setTitle("Quantidade real contada")
            .setMessage(mensagem)
            .setView(campo)
            .setPositiveButton("Salvar") { _, _ ->
                onSalvar(normalizarQuantidade(campo.text.toString()))
            }
            .setNegativeButton("Cancelar", null)
            .create()
        dialogo.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE
        )
        dialogo.show()
        campo.requestFocus()
    }
}
