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
    // Quantidade real contada na loja (v1.0.7): só existe com o status
    // AJUSTE DE ESTOQUE, quando o gerente informa quanto tem de verdade.
    // Mesma forma canônica do estoque ("12", "12.5"). Trocar de status
    // limpa o valor.
    var estoqueReal: String? = null,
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

/** Normaliza a quantidade digitada pelo gerente para a forma canônica
 *  guardada no item ("12", "12.5"): aceita vírgula ou ponto decimal,
 *  tira zeros à direita da fração. Vazio ou não numérico devolve null
 *  (status aplicado sem valor real). */
fun normalizarQuantidade(texto: String?): String? {
    val limpo = texto?.trim().orEmpty()
    if (limpo.isEmpty()) return null
    val numero = limpo.replace(',', '.').toDoubleOrNull() ?: return null
    if (numero < 0) return null
    return if (numero == numero.toLong().toDouble()) {
        numero.toLong().toString()
    } else {
        val canonico = limpo.replace(',', '.').trimEnd('0').trimEnd('.')
        if (canonico.startsWith(".")) "0$canonico" else canonico
    }
}

/** Linha de estoque do cartão do item (lista e revisão):
 *  "Estoque no sistema: X · Real: Y" quando os dois existem, só um
 *  deles quando só um existe, null quando nenhum (linha escondida). */
fun linhaEstoque(item: ItemRuptura): String? {
    val sistema = formatarEstoque(item.estoque)
    val real = formatarEstoque(item.estoqueReal)
    return when {
        sistema != null && real != null -> "Estoque no sistema: $sistema · Real: $real"
        sistema != null -> "Estoque no sistema: $sistema"
        real != null -> "Real: $real"
        else -> null
    }
}

/** Texto da célula STATUS na planilha gerada: o valor real vai junto
 *  do status, sem coluna nova no modelo oficial (decisão do Felipe,
 *  2026-12-11) — "AJUSTE DE ESTOQUE (real: 12)". Sem valor real, é o
 *  status puro, como sempre foi. */
fun statusParaPlanilha(item: ItemRuptura): String {
    val status = item.status ?: return ""
    val real = formatarEstoque(item.estoqueReal)
    return if (status == Lojas.STATUS_AJUSTE_ESTOQUE && real != null) {
        "$status (real: $real)"
    } else {
        status
    }
}
