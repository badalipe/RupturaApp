package com.redemarket.ruptura

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Tela 4 (Histórico): rupturas já geradas, com data, loja e quantidade
 *  de itens. Toque compartilha de novo; segurar apaga o registro e o
 *  arquivo. */
class HistoricoActivity : AppCompatActivity() {

    private lateinit var store: HistoricoRupturasStore
    private lateinit var adapter: HistoricoAdapter
    private lateinit var listaHistorico: RecyclerView
    private lateinit var txtVazio: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EdgeToEdge.configure(this)
        setContentView(R.layout.activity_historico)
        EdgeToEdge.applyInsetsToContent(this)

        store = HistoricoRupturasStore(this)
        listaHistorico = findViewById(R.id.listaHistorico)
        txtVazio = findViewById(R.id.txtVazio)

        adapter = HistoricoAdapter(
            onClique = { ruptura -> compartilhar(ruptura) },
            onLongo = { ruptura -> confirmarApagar(ruptura) }
        )
        listaHistorico.layoutManager = LinearLayoutManager(this)
        listaHistorico.adapter = adapter

        findViewById<Button>(R.id.btnVoltar).setOnClickListener { finish() }
        atualizar()
    }

    override fun onResume() {
        super.onResume()
        store.recarregar()
        atualizar()
    }

    private fun atualizar() {
        val lista = store.todos()
        adapter.atualizar(lista)
        listaHistorico.visibility = if (lista.isEmpty()) View.GONE else View.VISIBLE
        txtVazio.visibility = if (lista.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun compartilhar(ruptura: RupturaGerada) {
        val arquivo = File(filesDir, "ruptura/${ruptura.arquivo}")
        if (!arquivo.exists()) {
            Toast.makeText(this, "O arquivo não está mais no aparelho.", Toast.LENGTH_LONG).show()
            return
        }
        Compartilhar.compartilharPlanilha(this, arquivo)
    }

    private fun confirmarApagar(ruptura: RupturaGerada) {
        AlertDialog.Builder(this)
            .setTitle("Apagar esta ruptura?")
            .setMessage("${ruptura.arquivo} será apagado do aparelho junto com o registro.")
            .setPositiveButton("Apagar") { _, _ ->
                store.remover(ruptura.id)
                atualizar()
                Toast.makeText(this, "Ruptura apagada.", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("Cancelar", null)
            .show()
    }

    private class HistoricoAdapter(
        private val onClique: (RupturaGerada) -> Unit,
        private val onLongo: (RupturaGerada) -> Unit
    ) : RecyclerView.Adapter<HistoricoAdapter.VH>() {

        private var lista: List<RupturaGerada> = emptyList()
        private val fData = SimpleDateFormat("dd/MM/yyyy HH:mm", Locale("pt", "BR"))

        fun atualizar(nova: List<RupturaGerada>) {
            lista = nova
            notifyDataSetChanged()
        }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val titulo: TextView = v.findViewById(R.id.txtTitulo)
            val arquivo: TextView = v.findViewById(R.id.txtArquivo)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_historico, parent, false)
            return VH(v)
        }

        override fun onBindViewHolder(holder: VH, position: Int) {
            val r = lista[position]
            holder.titulo.text = "${fData.format(Date(r.data))} · ${r.loja} · ${r.itens} itens"
            holder.arquivo.text = r.arquivo
            holder.itemView.setOnClickListener { onClique(r) }
            holder.itemView.setOnLongClickListener { onLongo(r); true }
        }

        override fun getItemCount(): Int = lista.size
    }
}
