package com.redemarket.ruptura

/** Listas oficiais tiradas da planilha RUPTURA_DE_ESTOQUE__1.ods —
 *  exatamente como estão no arquivo, sem inventar nada.
 *
 *  Lojas: validação val1, célula B1 da aba RUPTURA (14 lojas).
 *  Status: validação val2, coluna E (14 opções, texto exato). */
object Lojas {
    val TODAS = listOf(
        "01-ITAPERUNA", "02-M-RIBEIRA", "03-CENTRO", "04-PARATY",
        "05-PEREQUE", "07-PARATY2", "08-CAIS", "09-BALNEARIO",
        "10-N.ANGRA", "11-ENSEADA", "13-MAMBUCABA", "14-LAPA",
        "15-ITAGUAI", "16-FRADE"
    )

    /** Loja padrão do aparelho (D4): a do Felipe; trocável em Ajustes e
     *  na tela principal. */
    const val PADRAO = "07-PARATY2"

    /** Único status que pede a quantidade real contada (v1.0.7): ao
     *  aplicar, o app abre o diálogo do valor real, que vai junto do
     *  status na planilha gerada. Declarado antes da lista STATUS
     *  porque a lista o usa no inicializador. */
    const val STATUS_AJUSTE_ESTOQUE = "AJUSTE DE ESTOQUE"

    val STATUS = listOf(
        "PRODUTO ZERADO",
        "ESTOQUE BAIXO",
        "SOMENTE ÁREA DE VENDA",
        "NÃO CADASTRADO",
        "ESTOQUE - 5 DIAS",
        "ESTOQUE -4 DIAS",
        "ESTOQUE -3 DIAS",
        "ESTOQUE -2 DIAS",
        "ESTOQUE - 1 DIA",
        "NÃO ATIVO NA LOJA",
        STATUS_AJUSTE_ESTOQUE,
        "ESTOQUE ERRADO",
        "ESTOQUE VIRTUAL/ ACERTO DE ESTOQUE",
        "EXCESSO DE ESTOQUE DE DIAS/ MOVIMENTAR ENTRE LOJA"
    )

    /** Status do item manual (D5): produto que nem cadastro tem. */
    const val STATUS_NAO_CADASTRADO = "NÃO CADASTRADO"
}
