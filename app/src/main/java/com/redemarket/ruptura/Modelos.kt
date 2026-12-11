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
    // Quantidade em estoque no sistema, vinda da coluna ESTOQUE da
    // planilha semanal (v1.0.6). Null = planilha sem a coluna, produto
    // sem quantidade informada ou item manual.
    val estoque: String? = null,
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

/** Formata a quantidade em estoque para exibição: inteiro sem casas
 *  decimais ("12"), fração com vírgula ("12,5" — produto por kg).
 *  Null/vazio devolve null (a interface esconde a linha). */
fun formatarEstoque(bruto: String?): String? {
    val limpo = bruto?.trim().orEmpty()
    if (limpo.isEmpty()) return null
    val numero = limpo.replace(',', '.').toDoubleOrNull() ?: return limpo
    return if (numero == numero.toLong().toDouble()) {
        numero.toLong().toString()
    } else {
        limpo.replace('.', ',').trimEnd('0').trimEnd(',')
    }
}
