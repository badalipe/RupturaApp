package com.redemarket.ruptura

import java.util.UUID

/** Um item da ruptura em andamento (o rascunho).
 *  - codigo null = item manual (D5): entra na planilha sem código
 *    interno, com a descrição digitada e status NÃO CADASTRADO.
 *  - status null = gerente ainda não marcou (D3: obrigatório — o botão
 *    Gerar só libera quando todos têm status). */
data class ItemRuptura(
    val id: String = UUID.randomUUID().toString(),
    val codigo: String?,
    val descricao: String,
    val comprador: String,
    val ean: String,
    var status: String?,
    val manual: Boolean,
    val adicionadoEm: Long = System.currentTimeMillis()
) {
    /** Chave de duplicidade (RF08): código interno para item de catálogo,
     *  descrição normalizada para item manual. */
    fun chaveDuplicidade(): String =
        if (manual) "M:" + Busca.normalizar(descricao)
        else "C:" + (codigo ?: "")
}

/** Uma ruptura já gerada (Histórico): só os metadados — o arquivo .xlsx
 *  mora em files/ruptura/ com o nome padronizado. */
data class RupturaGerada(
    val id: String,
    val arquivo: String,
    val loja: String,
    val data: Long,
    val itens: Int
)
