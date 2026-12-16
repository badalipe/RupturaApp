package com.redemarket.ruptura

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.snackbar.Snackbar
import java.io.File
import java.util.concurrent.Executors

/** Tela 1 (Busca) + Tela 2 (Lista da ruptura).
 *
 *  O app abre direto na lista em andamento (o rascunho): no topo, a
 *  loja padrão (tocável) e a data do catálogo; abaixo, o campo de busca
 *  com autocompletar, o scanner e o botão de item manual; por fim, os
 *  itens da ronda, cada um com o seu status. Deslizar um item para a
 *  esquerda remove (com Desfazer). Tudo é salvo como rascunho a cada
 *  mudança — fechar e reabrir não perde nada (T6). */
class MainActivity : AppCompatActivity() {

    private lateinit var catalogoDb: CatalogoDb
    private lateinit var rascunhoStore: RascunhoStore
    private lateinit var prefs: android.content.SharedPreferences

    private val itens = ArrayList<ItemRuptura>()
    private var lojaAtual: String = Lojas.PADRAO
    private var ultimoStatus: String? = null

    private lateinit var txtLoja: TextView
    private lateinit var txtCatalogo: TextView
    private lateinit var txtResumo: TextView
    private lateinit var edtBusca: EditText
    private lateinit var listaSugestoes: RecyclerView
    private lateinit var listaItens: RecyclerView
    private lateinit var txtSemItens: TextView

    private lateinit var sugestaoAdapter: SugestaoAdapter
    private lateinit var itemAdapter: ItemAdapter

    private val pool = Executors.newSingleThreadExecutor()
    private val buscaHandler = Handler(Looper.getMainLooper())
    private var buscaPendente: Runnable? = null
    private var ultimaBusca = ""
    // Data de modificação do arquivo do catálogo na última abertura do
    // banco — o onResume só reabre o banco quando ela muda (importação).
    private var ultimaModificacaoCatalogo: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Registro de uso para o painel do Felipe: thread de fundo,
        // no máximo a cada 6 horas, falha silenciosa (RegistroUso).
        RegistroUso.registrar(this)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_main)
        EdgeToEdge.applyInsetsToContent(this)
        findViewById<TextView>(R.id.txtRodape).text =
            "Desenvolvido por Encarregado Felipe Farizeli · v${BuildConfig.VERSION_NAME}"

        prefs = getSharedPreferences("ruptura_prefs", MODE_PRIVATE)
        catalogoDb = CatalogoDb.abrir(this)
        ultimaModificacaoCatalogo = File(filesDir, "catalogo.db").lastModified()
        rascunhoStore = RascunhoStore(this)

        txtLoja = findViewById(R.id.txtLoja)
        txtCatalogo = findViewById(R.id.txtCatalogo)
        txtResumo = findViewById(R.id.txtResumo)
        edtBusca = findViewById(R.id.edtBusca)
        listaSugestoes = findViewById(R.id.listaSugestoes)
        listaItens = findViewById(R.id.listaItens)
        txtSemItens = findViewById(R.id.txtSemItens)

        carregarRascunho()

        sugestaoAdapter = SugestaoAdapter { produto -> adicionarProduto(produto) }
        listaSugestoes.layoutManager = LinearLayoutManager(this)
        listaSugestoes.adapter = sugestaoAdapter

        itemAdapter = ItemAdapter(
            itens,
            onStatus = { item -> marcarStatus(item) },
            onClique = { item -> marcarStatus(item) }
        )
        listaItens.layoutManager = LinearLayoutManager(this)
        listaItens.adapter = itemAdapter
        ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(0, ItemTouchHelper.LEFT) {
            override fun onMove(
                recyclerView: RecyclerView,
                viewHolder: RecyclerView.ViewHolder,
                target: RecyclerView.ViewHolder
            ): Boolean = false

            override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) {
                val pos = viewHolder.adapterPosition
                if (pos < 0 || pos >= itens.size) return
                val removido = itens.removeAt(pos)
                salvarRascunho()
                atualizarLista()
                Snackbar.make(
                    findViewById(R.id.rootMain),
                    "Item removido: ${removido.descricao}",
                    Snackbar.LENGTH_LONG
                ).setAction("Desfazer") {
                    itens.add(pos.coerceAtMost(itens.size), removido)
                    salvarRascunho()
                    atualizarLista()
                }.show()
            }
        }).attachToRecyclerView(listaItens)

        edtBusca.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                agendarBusca(s?.toString() ?: "")
            }
        })
        edtBusca.setOnEditorActionListener { _, _, _ ->
            // Enter: adiciona a primeira sugestão, se houver.
            val primeira = sugestaoAdapter.primeira()
            if (primeira != null) {
                adicionarProduto(primeira)
                true
            } else false
        }

        findViewById<ImageButton>(R.id.btnScan).setOnClickListener {
            startActivityForResult(Intent(this, ScannerActivity::class.java), REQ_SCAN)
        }
        findViewById<Button>(R.id.btnManual).setOnClickListener { mostrarDialogoManual() }
        txtLoja.setOnClickListener { mostrarSeletorLoja() }
        findViewById<ImageButton>(R.id.btnAjustes).setOnClickListener {
            startActivityForResult(Intent(this, AjustesActivity::class.java), REQ_AJUSTES)
        }
        findViewById<Button>(R.id.btnRevisar).setOnClickListener {
            startActivity(Intent(this, RevisaoActivity::class.java))
        }

        atualizarTopo()
        atualizarLista()
        Atualizador.verificar(this)
        // Fonte direta de estoque (v1.0.10): baixa em segundo plano
        // sem travar a tela; se aplicar estoque novo, o topo reflete.
        // Itens já no rascunho mantêm a quantidade de quando entraram.
        EstoqueRemoto.verificar(this) { atualizarTopo() }
    }

    override fun onResume() {
        super.onResume()
        // Ajustes pode ter trocado a loja padrão, importado catálogo novo
        // ou limpado o rascunho — recarrega tudo do disco.
        // O banco só é reaberto se o arquivo mudou (importação): reabrir
        // sempre aqui é perigoso, porque onActivityResult roda ANTES de
        // onResume — a busca do scanner rodaria com o banco fechado e a
        // exceção, engolida pelo runCatching do lookup, viraria um falso
        // "não está no catálogo".
        val arquivoCatalogo = File(filesDir, "catalogo.db")
        if (arquivoCatalogo.lastModified() != ultimaModificacaoCatalogo) {
            CatalogoDb.esquecerInstancia()
            catalogoDb = CatalogoDb.abrir(this)
            ultimaModificacaoCatalogo = arquivoCatalogo.lastModified()
        }
        rascunhoStore.recarregar()
        carregarRascunho()
        atualizarTopo()
        atualizarLista()
    }

    override fun onDestroy() {
        Atualizador.descartar()
        pool.shutdownNow()
        super.onDestroy()
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SCAN && resultCode == RESULT_OK) {
            val codigo = data?.getStringExtra("codigo")?.trim().orEmpty()
            if (codigo.isEmpty()) return
            // RF04: escaneou, o produto entra direto na lista.
            // Síncrono de propósito: é uma única consulta indexada e
            // rápida, e nenhuma reabertura de banco no onResume (que vem
            // logo depois) pode interferir nela.
            val produto = catalogoDb.porCodigo(codigo)
            if (produto != null) {
                adicionarProduto(produto)
                Toast.makeText(
                    this, "Adicionado: ${produto.descricao.trim()}",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                Toast.makeText(
                    this,
                    "Código $codigo não está no catálogo — use \"Produto não cadastrado\".",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    // ---------- Rascunho ----------

    private fun carregarRascunho() {
        val salvos = rascunhoStore.itens()
        itens.clear()
        itens.addAll(salvos)
        val lojaSalva = rascunhoStore.loja
        lojaAtual = when {
            lojaSalva.isNotBlank() -> lojaSalva
            else -> prefs.getString("loja_padrao", Lojas.PADRAO) ?: Lojas.PADRAO
        }
    }

    private fun salvarRascunho() {
        rascunhoStore.salvar(lojaAtual, itens)
    }

    // ---------- Topo e listas ----------

    private fun atualizarTopo() {
        txtLoja.text = "Loja $lojaAtual"
        val meta = catalogoDb.metaInfo()
        val data = meta["versao_data"] ?: "—"
        val total = meta["total"]?.toIntOrNull()?.let { "%,d".format(it) } ?: "—"
        txtCatalogo.text = "Catálogo $data · $total produtos"
    }

    private fun atualizarLista() {
        val semStatus = itens.count { it.status.isNullOrBlank() }
        txtResumo.text = when {
            itens.isEmpty() -> "Nenhum item na lista"
            semStatus == 0 -> "${itens.size} itens · todos com status"
            else -> "${itens.size} itens · $semStatus sem status"
        }
        txtSemItens.visibility = if (itens.isEmpty()) View.VISIBLE else View.GONE
        listaItens.visibility = if (itens.isEmpty()) View.GONE else View.VISIBLE
        itemAdapter.notifyDataSetChanged()
    }

    // ---------- Busca (RF02/RF03) ----------

    private fun agendarBusca(termo: String) {
        buscaPendente?.let { buscaHandler.removeCallbacks(it) }
        val trabalho = Runnable { executarBusca(termo) }
        buscaPendente = trabalho
        buscaHandler.postDelayed(trabalho, 150)
    }

    private fun executarBusca(termo: String) {
        val limpo = termo.trim()
        if (limpo.isEmpty() || limpo == ultimaBusca && sugestaoAdapter.itemCount > 0) {
            if (limpo.isEmpty()) runOnUiThread { mostrarSugestoes(emptyList()) }
            return
        }
        ultimaBusca = limpo
        pool.execute {
            val resultados = if (Busca.ehCodigo(limpo)) {
                catalogoDb.buscarPorCodigoDigitado(limpo)
            } else {
                catalogoDb.buscarPorNome(limpo)
            }
            runOnUiThread { mostrarSugestoes(resultados) }
        }
    }

    private fun mostrarSugestoes(resultados: List<CatalogoDb.Produto>) {
        sugestaoAdapter.atualizar(resultados)
        listaSugestoes.visibility = if (resultados.isEmpty()) View.GONE else View.VISIBLE
    }

    // ---------- Adicionar / duplicidade / status ----------

    private fun adicionarProduto(produto: CatalogoDb.Produto) {
        val novo = ItemRuptura(
            codigo = produto.codigo,
            descricao = produto.descricao.trim(),
            comprador = produto.comprador,
            ean = produto.ean,
            status = null,
            manual = false,
            estoque = produto.estoque
        )
        adicionarItem(novo)
        edtBusca.setText("")
        mostrarSugestoes(emptyList())
    }

    private fun adicionarItem(novo: ItemRuptura) {
        val duplicado = itens.find { it.chaveDuplicidade() == novo.chaveDuplicidade() }
        if (duplicado != null) {
            // RF08: avisa a duplicidade antes de gerar — nunca soma em silêncio.
            AlertDialog.Builder(this)
                .setTitle("Produto já está na lista")
                .setMessage(
                    "\"${duplicado.descricao}\" já foi lançado" +
                        (duplicado.status?.let { " com status $it" } ?: " (sem status)") +
                        ". Quer adicionar de novo mesmo assim?"
                )
                .setPositiveButton("Adicionar mesmo assim") { _, _ ->
                    confirmarAdicao(novo)
                }
                .setNegativeButton("Cancelar", null)
                .show()
            return
        }
        confirmarAdicao(novo)
    }

    private fun confirmarAdicao(novo: ItemRuptura) {
        itens.add(novo)
        salvarRascunho()
        atualizarLista()
    }

    private fun marcarStatus(item: ItemRuptura) {
        // O Dialogos aplica o status (e o valor real, no AJUSTE DE
        // ESTOQUE) direto no item; aqui só guarda o último usado,
        // salva o rascunho e redesenha.
        Dialogos.mostrarDialogoStatus(this, item, ultimoStatus) { aplicado ->
            ultimoStatus = aplicado
            salvarRascunho()
            atualizarLista()
        }
    }

    /** Item manual (D5/RF16): descrição livre + status NÃO CADASTRADO,
     *  entra na planilha sem código interno. */
    private fun mostrarDialogoManual() {
        val campo = EditText(this).apply {
            hint = "Descrição do produto"
            setSingleLine()
        }
        val pad = (20 * resources.displayMetrics.density).toInt()
        campo.setPadding(pad, pad / 2, pad, pad / 2)
        AlertDialog.Builder(this)
            .setTitle("Produto não cadastrado")
            .setMessage("Descreva o produto que não está no catálogo. Ele entra na planilha com o status NÃO CADASTRADO e sem código interno.")
            .setView(campo)
            .setPositiveButton("Adicionar") { _, _ ->
                val descricao = campo.text.toString().trim()
                if (descricao.isEmpty()) {
                    Toast.makeText(this, "Escreva a descrição do produto.", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                adicionarItem(
                    ItemRuptura(
                        codigo = null,
                        descricao = descricao.uppercase(),
                        comprador = "",
                        ean = "",
                        status = Lojas.STATUS_NAO_CADASTRADO,
                        manual = true
                    )
                )
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    /** Seletor de loja no visual do app (diálogo escuro, código + nome
     *  por linha, loja atual destacada). Ao tocar, troca a loja, salva
     *  o rascunho, atualiza o topo e fecha — igual ao seletor antigo. */
    private fun mostrarSeletorLoja() {
        val vista = layoutInflater.inflate(R.layout.dialog_seletor_loja, null)
        val lista = vista.findViewById<RecyclerView>(R.id.listaLojas)
        val btnCancelar = vista.findViewById<TextView>(R.id.btnCancelarSeletor)
        val dialogo = AlertDialog.Builder(this)
            .setView(vista)
            .create()
        lista.layoutManager = LinearLayoutManager(this)
        lista.adapter = LojaAdapter(Lojas.TODAS, lojaAtual) { escolhida ->
            lojaAtual = escolhida
            salvarRascunho()
            atualizarTopo()
            dialogo.dismiss()
        }
        btnCancelar.setOnClickListener { dialogo.dismiss() }
        dialogo.show()
        dialogo.window?.setBackgroundDrawableResource(android.R.color.transparent)
    }

    private class LojaAdapter(
        private val lojas: List<String>,
        private val atual: String,
        private val onEscolha: (String) -> Unit
    ) : RecyclerView.Adapter<LojaAdapter.VH>() {

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val txtCodigo: TextView = v.findViewById(R.id.txtCodigoLoja)
            val txtNome: TextView = v.findViewById(R.id.txtNomeLoja)
            val txtCheck: TextView = v.findViewById(R.id.txtCheckLoja)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_loja, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(h: VH, pos: Int) {
            // Divide no primeiro "-": "02" + "M-RIBEIRA", "07" + "PARATY2".
            val loja = lojas[pos]
            val partes = loja.split("-", limit = 2)
            h.txtCodigo.text = partes.getOrNull(0) ?: loja
            h.txtNome.text = partes.getOrNull(1) ?: ""
            val selecionada = loja == atual
            h.txtCheck.visibility = if (selecionada) View.VISIBLE else View.INVISIBLE
            h.itemView.setBackgroundResource(
                if (selecionada) R.drawable.bg_loja_selecionada else R.drawable.bg_card_normal
            )
            h.itemView.setOnClickListener { onEscolha(loja) }
        }

        override fun getItemCount() = lojas.size
    }

    // ---------- Adaptadores ----------

    private class SugestaoAdapter(
        private val onClique: (CatalogoDb.Produto) -> Unit
    ) : RecyclerView.Adapter<SugestaoAdapter.VH>() {

        private var lista: List<CatalogoDb.Produto> = emptyList()

        fun atualizar(nova: List<CatalogoDb.Produto>) {
            lista = nova
            notifyDataSetChanged()
        }

        fun primeira(): CatalogoDb.Produto? = lista.firstOrNull()

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val descricao: TextView = v.findViewById(R.id.txtDescricao)
            val detalhe: TextView = v.findViewById(R.id.txtDetalhe)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_sugestao, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val p = lista[position]
            holder.descricao.text = p.descricao.trim()
            holder.detalhe.text = "Cód. ${p.codigo} · ${p.comprador}" +
                (if (p.ean.isBlank()) " · sem EAN" else " · EAN ${p.ean}") +
                (formatarEstoque(p.estoque)?.let { " · Estoque: $it" } ?: "")
            holder.itemView.setOnClickListener { onClique(p) }
        }

        override fun getItemCount(): Int = lista.size
    }

    private class ItemAdapter(
        private val lista: List<ItemRuptura>,
        private val onStatus: (ItemRuptura) -> Unit,
        private val onClique: (ItemRuptura) -> Unit
    ) : RecyclerView.Adapter<ItemAdapter.VH>() {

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
            holder.detalhe.text = if (item.manual) {
                "Item manual · sem código interno"
            } else {
                "Cód. ${item.codigo} · ${item.comprador}" +
                    if (item.ean.isBlank()) " · sem EAN" else " · EAN ${item.ean}"
            }
            val estoque = linhaEstoque(item)
            if (estoque != null) {
                holder.estoque.text = estoque
                holder.estoque.visibility = View.VISIBLE
            } else {
                holder.estoque.visibility = View.GONE
            }
            val status = item.status
            if (status.isNullOrBlank()) {
                holder.status.text = "Toque para marcar o status"
                holder.status.setBackgroundResource(R.drawable.bg_status_falta)
            } else {
                holder.status.text = status
                holder.status.setBackgroundResource(R.drawable.bg_status_ok)
            }
            holder.status.setOnClickListener { onStatus(item) }
            holder.itemView.setOnClickListener { onClique(item) }
        }

        override fun getItemCount(): Int = lista.size
    }

    companion object {
        private const val REQ_SCAN = 42
        private const val REQ_AJUSTES = 44
    }
}
