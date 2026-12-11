package com.redemarket.ruptura

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning

/** Scanner de código de barras — o mesmo do ComparaPreço (Google Code
 *  Scanner via ML Kit). Devolve o código lido em "codigo". */
class ScannerActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val scanner = GmsBarcodeScanning.getClient(this)

        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val codigo = barcode.rawValue
                if (codigo.isNullOrBlank()) {
                    finish()
                    return@addOnSuccessListener
                }
                val intent = Intent().apply { putExtra("codigo", codigo) }
                setResult(RESULT_OK, intent)
                finish()
            }
            .addOnCanceledListener {
                finish()
            }
            .addOnFailureListener { e ->
                Toast.makeText(this, "Erro: " + e.message, Toast.LENGTH_SHORT).show()
                finish()
            }
    }
}
