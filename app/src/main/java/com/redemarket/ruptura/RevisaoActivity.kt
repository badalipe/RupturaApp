package com.redemarket.ruptura

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors

/** Tela 3 (Revisão e geração): resumo por comprador e por status, lista
 *  dos itens sem status (D3: o botão Gerar só libera com tudo marcado)
 *  e o botão Gerar planilha. Depois de gerar, mostra o arquivo e o
 *  compartilhamento — e o rascunho é limpo, porque a ronda terminou. */
class RevisaoActivity : AppCompatActivity() {

    private lateinit var rascunhoStore: RascunhoStore
    private lateinit var historicoStore: HistoricoRupturasStore
    private val itens = ArrayList<ItemRuptura>()
    private var lojaAtual: String = Lojas.PADRAO
    private var dataRonda: Long = System.currentTimeMillis()
    private var ultimoStatus: String? = null
    private var arquivoGerado: File? = null

    private lateinit var txtLojaData: TextView
    private lateinit var txtTotalItens: TextView
    private lateinit var txtPorComprador: TextView
    private lateinit var txtPorStatus: TextView
    private lateinit var txtTituloSemStatus: TextView
    private lateinit var listaSemStatus: RecyclerView
    private lateinit var txtAviso: TextView
    private lateinit var btnGerar: Button
    private lateinit var boxGerado: View
    private lateinit var txtArquivo: TextView

    private val pool = Executors.newSingleThreadExecutor()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_revisao)
        EdgeToEdge.applyInsetsToContent(this)

        rascunhoStore = RascunhoStore(this)
        historicoStore = HistoricoRupturasStore(this)
        itens.addAll(rascunhoStore.itens())
        lojaAtual = rascunhoStore.loja.ifBlank {
            getSharedPreferences("ruptura_prefs", MODE_PRIVATE)
                .getString("loja_padrao", Lojas.PADRAO) ?: Lojas.PADRAO
        }
        dataRonda = rascunhoStore.criadoEm.takeIf { it > 0 } ?: System.currentTimeMillis()
        ultimoStatus = itens.mapNotNull { it.status }.lastOrNull()

        txtLojaData = findViewById(R.id.txtLojaData)
        txtTotalItens = findViewById(R.id.txtTotalItens)
        txtPorComprador = findViewById(R.id.txtPorComprador)
        txtPorStatus = findViewById(R.id.txtPorStatus)
        txtTituloSemStatus = findViewById(R.id.txtTituloSemStatus)
        listaSemStatus = findViewById(R.id.listaSemStatus)
        txtAviso = findViewById(R.id.txtAviso)
        btnGerar = findViewById(R.id.btnGerar)
        boxGerado = findViewById(R.id.boxGerado)
        txtArquivo = findViewById(R.id.txtArquivo)

        listaSemStatus.layoutManager = LinearLayoutManager(this)
        listaSemStatus.adapter = SemStatusAdapter(
            itens.filter { it.status.isNullOrBlank() }
        ) { item -> marcarStatus(item) }

        txtLojaData.text = "Loja $lojaAtual · ronda de " +
            SimpleDateFormat("dd/MM/yyyy", Locale("pt", "BR")).format(Date(dataRonda))

        btnGerar.setOnClickListener { gerarPlanilha() }
        findViewById<Button>(R.id.btnCompartilhar).setOnClickListener {
            arquivoGerado?.let { Compartilhar.compartilharPlanilha(this, it) }
        }
        findViewById<Button>(R.id.btnVerHistorico).setOnClickListener {
            startActivity(Intent(this, HistoricoActivity::class.java))
            finish()
        }
        findViewById<Button>(R.id.btnVoltar).setOnClickListener { finish() }

        atualizarResumo()
    }

    override fun onDestroy() {
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun atualizarResumo() {
        val semStatus = itens.filter { it.status.isNullOrBlank() }
        txtTotalItens.text = "${itens.size} itens · ${itens.map { it.comprador }.distinct().size} compradores"
        txtPorComprador.text = itens.groupBy { it.comprador.ifBlank { "Manual (sem comprador)" } }
            .entries.sortedByDescending { it.value.size }
            .joinToString("\n") { (comprador, lista) -> "$comprador: ${lista.size}" }
        txtPorStatus.text = itens.groupBy { it.status ?: "Sem status" }
            .entries.sortedByDescending { it.value.size }
            .joinToString("\n") { (status, lista) -> "$status: ${lista.size}" }

        val mostrarFalta = semStatus.isNotEmpty()
        txtTituloSemStatus.visibility = if (mostrarFalta) View.VISIBLE else View.GONE
        listaSemStatus.visibility = if (mostrarFalta) View.VISIBLE else View.GONE
        txtAviso.visibility = if (mostrarFalta) View.VISIBLE else View.GONE
        if (mostrarFalta) {
            txtTituloSemStatus.text = "Itens sem status (${semStatus.size}) — toque para marcar"
            txtAviso.text = "Marque o status de todos os itens para gerar a planilha."
        }
        btnGerar.isEnabled = itens.isNotEmpty() && semStatus.isEmpty()
        btnGerar.alpha = if (btnGerar.isEnabled) 1f else 0.5f
        if (itens.isEmpty()) txtAviso.apply {
            text = "A lista está vazia — volte e adicione produtos."
            visibility = View.VISIBLE
        }
    }

    private fun marcarStatus(item: ItemRuptura) {
        // O Dialogos aplica o status (e o valor real, no AJUSTE DE
        // ESTOQUE) direto no item; aqui só guarda o último usado,
        // salva o rascunho e atualiza o resumo.
        Dialogos.mostrarDialogoStatus(this, item, ultimoStatus) { aplicado ->
            ultimoStatus = aplicado
            rascunhoStore.salvar(lojaAtual, itens)
            (listaSemStatus.adapter as SemStatusAdapter).atualizar(
                itens.filter { it.status.isNullOrBlank() }
            )
            atualizarResumo()
        }
    }

    private fun gerarPlanilha() {
        val semStatus = itens.filter { it.status.isNullOrBlank() }
        if (itens.isEmpty()) {
            Toast.makeText(this, "A lista está vazia.", Toast.LENGTH_SHORT).show()
            return
        }
        if (semStatus.isNotEmpty()) {
            Toast.makeText(
                this,
                "Faltam ${semStatus.size} itens sem status. Marque todos antes de gerar.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        btnGerar.isEnabled = false
        btnGerar.text = "Gerando planilha..."
        pool.execute {
            try {
                val arquivo = GeradorPlanilha.gerar(
                    this, lojaAtual, dataRonda, System.currentTimeMillis(), itens
                )
                historicoStore.registrar(
                    RupturaGerada(
                        id = UUID.randomUUID().toString(),
                        arquivo = arquivo.name,
                        loja = lojaAtual,
                        data = System.currentTimeMillis(),
                        itens = itens.size
                    )
                )
                rascunhoStore.limpar()
                runOnUiThread {
                    arquivoGerado = arquivo
                    txtArquivo.text = arquivo.name
                    boxGerado.visibility = View.VISIBLE
                    btnGerar.text = "Planilha gerada"
                    Toast.makeText(this, "Planilha gerada: ${arquivo.name}", Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    btnGerar.isEnabled = true
                    btnGerar.text = "Gerar planilha"
                    Toast.makeText(
                        this,
                        "Não consegui gerar a planilha: ${e.message}",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    private class SemStatusAdapter(
        private var lista: List<ItemRuptura>,
        private val onClique: (ItemRuptura) -> Unit
    ) : RecyclerView.Adapter<SemStatusAdapter.VH>() {

        fun atualizar(nova: List<ItemRuptura>) {
            lista = nova
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val descricao: TextView = v.findViewById(R.id.txtDescricao)
            val detalhe: TextView = v.findViewById(R.id.txtDetalhe)
            val estoque: TextView = v.findViewById(R.id.txtEstoque)
            val status: TextView = v.findViewById(R.id.txtStatus)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_ruptura, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val item = lista[position]
            holder.descricao.text = item.descricao
            holder.detalhe.text = if (item.manual) "Item manual · sem código interno"
            else "Cód. ${item.codigo} · ${item.comprador}"
            val estoque = linhaEstoque(item)
            if (estoque != null) {
                holder.estoque.text = estoque
                holder.estoque.visibility = View.VISIBLE
            } else {
                holder.estoque.visibility = View.GONE
            }
            holder.status.text = "Toque para marcar o status"
            holder.status.setBackgroundResource(R.drawable.bg_status_falta)
            holder.itemView.setOnClickListener { onClique(item) }
            holder.status.setOnClickListener { onClique(item) }
        }

        override fun getItemCount(): Int = lista.size
    }
}
