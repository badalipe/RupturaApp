package com.redemarket.ruptura

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import java.util.concurrent.Executors

/** Tela de Ajustes (reaproveitada do ComparaPreço): versão do app,
 *  loja padrão do aparelho (D4), data da versão do catálogo em uso
 *  (D7), importação de catálogo novo (RF15) e limpezas seguras.
 *  Nenhuma senha é exibida aqui — o app não tem login na v1. */
class AjustesActivity : AppCompatActivity() {

    private lateinit var catalogoDb: CatalogoDb
    private lateinit var rascunhoStore: RascunhoStore
    private lateinit var historicoStore: HistoricoRupturasStore
    private lateinit var prefs: android.content.SharedPreferences

    private lateinit var txtCatalogoInfo: TextView
    private lateinit var txtRascunhoInfo: TextView
    private lateinit var txtHistoricoInfo: TextView

    private val pool = Executors.newSingleThreadExecutor()
    private var spinnerPronto = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_ajustes)
        EdgeToEdge.applyInsetsToContent(this)

        catalogoDb = CatalogoDb.abrir(this)
        rascunhoStore = RascunhoStore(this)
        historicoStore = HistoricoRupturasStore(this)
        prefs = getSharedPreferences("ruptura_prefs", MODE_PRIVATE)

        findViewById<TextView>(R.id.txtVersao).text =
            "Versão ${BuildConfig.VERSION_NAME} (código ${BuildConfig.VERSION_CODE})"

        txtCatalogoInfo = findViewById(R.id.txtCatalogoInfo)
        txtRascunhoInfo = findViewById(R.id.txtRascunhoInfo)
        txtHistoricoInfo = findViewById(R.id.txtHistoricoInfo)

        val spnLoja = findViewById<Spinner>(R.id.spnLoja)
        val adapter = ArrayAdapter(
            this, android.R.layout.simple_spinner_item, Lojas.TODAS
        ).apply {
            setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spnLoja.adapter = adapter
        val lojaAtual = prefs.getString("loja_padrao", Lojas.PADRAO) ?: Lojas.PADRAO
        spnLoja.setSelection(Lojas.TODAS.indexOf(lojaAtual).coerceAtLeast(0))
        spnLoja.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                if (!spinnerPronto) {
                    spinnerPronto = true
                    return
                }
                prefs.edit().putString("loja_padrao", Lojas.TODAS[pos]).apply()
                Toast.makeText(
                    this@AjustesActivity,
                    "Loja padrão: ${Lojas.TODAS[pos]}",
                    Toast.LENGTH_SHORT
                ).show()
            }

            override fun onNothingSelected(parent: AdapterView<*>?) {}
        }

        atualizarInfos()
        // Fonte direta (v1.0.10): confere estoque novo também aqui,
        // para a linha do estoque refletir sem sair da tela.
        EstoqueRemoto.verificar(this) { atualizarInfos() }

        findViewById<Button>(R.id.btnImportarCatalogo).setOnClickListener {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "application/vnd.oasis.opendocument.spreadsheet"
                putExtra(
                    Intent.EXTRA_MIME_TYPES,
                    arrayOf(
                        "application/vnd.oasis.opendocument.spreadsheet",
                        "application/octet-stream"
                    )
                )
            }
            startActivityForResult(intent, REQ_IMPORTAR)
        }

        findViewById<Button>(R.id.btnLimparRascunho).setOnClickListener {
            val qtd = rascunhoStore.itens().size
            if (qtd == 0) {
                Toast.makeText(this, "O rascunho já está vazio.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Limpar rascunho atual?")
                .setMessage("Apaga os $qtd itens da ruptura em andamento. Essa ação não pode ser desfeita.")
                .setPositiveButton("Limpar") { _, _ ->
                    rascunhoStore.limpar()
                    atualizarInfos()
                    Toast.makeText(this, "Rascunho apagado.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        findViewById<Button>(R.id.btnLimparHistorico).setOnClickListener {
            val qtd = historicoStore.todos().size
            if (qtd == 0) {
                Toast.makeText(this, "O histórico já está vazio.", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            AlertDialog.Builder(this)
                .setTitle("Limpar histórico e arquivos?")
                .setMessage("Apaga os $qtd registros do histórico e os arquivos .xlsx gerados. O rascunho em andamento não é apagado.")
                .setPositiveButton("Limpar") { _, _ ->
                    historicoStore.limpar()
                    atualizarInfos()
                    Toast.makeText(this, "Histórico apagado.", Toast.LENGTH_SHORT).show()
                }
                .setNegativeButton("Cancelar", null)
                .show()
        }

        findViewById<Button>(R.id.btnVerificarAtualizacao).setOnClickListener {
            Atualizador.verificar(this) {
                Toast.makeText(
                    this,
                    "Você já está na versão mais recente.",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }

        findViewById<Button>(R.id.btnVoltar).setOnClickListener { finish() }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_IMPORTAR && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            Toast.makeText(this, "Importando catálogo, aguarde...", Toast.LENGTH_SHORT).show()
            pool.execute {
                val resultado = ImportadorCatalogo.importar(this, uri)
                runOnUiThread {
                    resultado.onSuccess { r ->
                        CatalogoDb.esquecerInstancia()
                        catalogoDb = CatalogoDb.abrir(this)
                        atualizarInfos()
                        val estoqueTxt = if (r.comEstoque > 0) {
                            " · ${r.comEstoque} com estoque"
                        } else {
                            " · sem coluna de estoque"
                        }
                        Toast.makeText(
                            this,
                            "Catálogo atualizado: ${r.total} produtos" +
                                " (versão ${r.versaoData})$estoqueTxt.",
                            Toast.LENGTH_LONG
                        ).show()
                    }.onFailure { e ->
                        Toast.makeText(
                            this,
                            "Não consegui importar: ${e.message}",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun atualizarInfos() {
        val meta = catalogoDb.metaInfo()
        val data = meta["versao_data"] ?: "—"
        val total = meta["total"]?.toIntOrNull()?.let { "%,d".format(it) } ?: "—"
        val origem = meta["origem"] ?: "—"
        // Confirma para o Felipe se a coluna ESTOQUE foi lida na
        // importação (catálogo antigo/embutido não tem a chave).
        val comEstoque = meta["com_estoque"]?.toIntOrNull() ?: 0
        val estoqueData = EstoqueRemoto.formatarData(meta["estoque_atualizado_em"])
        val estoqueOrigem = when (meta["estoque_origem"]) {
            "automatico" -> " (automático)"
            "manual" -> " (planilha importada)"
            else -> ""
        }
        val estoqueLinha = when {
            comEstoque > 0 && estoqueData != null ->
                "Estoque atualizado em $estoqueData$estoqueOrigem · " +
                    "${"%,d".format(comEstoque)} produtos com quantidade"
            comEstoque > 0 ->
                "Estoque no sistema: ${"%,d".format(comEstoque)} produtos com quantidade"
            else -> "Estoque: aguardando a primeira lista automática"
        }
        txtCatalogoInfo.text =
            "Catálogo de $data · $total produtos\nOrigem: $origem\n$estoqueLinha"

        val qtdRascunho = rascunhoStore.itens().size
        txtRascunhoInfo.text = if (qtdRascunho == 0) "Rascunho vazio."
        else "Rascunho com $qtdRascunho itens (loja ${rascunhoStore.loja.ifBlank { "—" }})."

        val qtdHistorico = historicoStore.todos().size
        txtHistoricoInfo.text = if (qtdHistorico == 0) "Histórico vazio."
        else "$qtdHistorico rupturas geradas guardadas no aparelho."
    }

    companion object {
        private const val REQ_IMPORTAR = 45
    }
}
