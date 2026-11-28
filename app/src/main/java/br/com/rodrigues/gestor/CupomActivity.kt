package br.com.rodrigues.gestor

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.*
import androidx.core.content.FileProvider
import br.com.rodrigues.gestor.importacao.IfoodReceiptParser
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.File

class CupomActivity : Activity() {
    private lateinit var tela: LinearLayout
    private lateinit var editor: EditText
    private var numero = ""
    private var arquivo: File? = null
    private val pasta get() = File(filesDir,"cupons").apply { mkdirs() }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        PDFBoxResourceLoader.init(applicationContext)
        tela = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(28,36,28,28)
            fitsSystemWindows = true
        }
        setContentView(ScrollView(this).apply { fitsSystemWindows = true; addView(tela) })
        val antigo = state?.getString("arquivo")?.let { File(pasta,it) }
        if (antigo?.isFile == true) pronto(antigo)
        else if (state?.containsKey("texto") == true) {
            numero = state.getString("numero").orEmpty()
            revisar(state.getString("texto").orEmpty())
        } else {
            inicio()
            if (intent.action == Intent.ACTION_SEND)
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::importar)
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        arquivo?.let { out.putString("arquivo",it.name) }
        if (::editor.isInitialized && editor.parent != null) {
            out.putString("texto",editor.text.toString()); out.putString("numero",numero)
        }
    }
    private fun titulo(t: String) { tela.addView(TextView(this).apply { text=t; textSize=23f }) }
    private fun botao(t: String, acao: ()->Unit) {
        tela.addView(Button(this).apply { text=t; isAllCaps=false; setOnClickListener { acao() } })
    }
    private fun inicio() {
        arquivo=null; tela.removeAllViews(); titulo("Cupons do iFood")
        botao("Importar PDF do iFood") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE),1)
        }
        pasta.listFiles()?.filter { it.extension=="pdf" }?.sortedByDescending { it.lastModified() }?.forEach {
            botao(it.nameWithoutExtension.replace('-',' ')) { pronto(it) }
        }
    }
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request,result,data)
        val uri = data?.data ?: return
        if (result != RESULT_OK) return
        if (request == 1) importar(uri)
        if (request == 2) runCatching {
            val pdf = requireNotNull(arquivo)
            requireNotNull(contentResolver.openOutputStream(uri,"wt")).use { out -> pdf.inputStream().use { it.copyTo(out) } }
        }.onSuccess { Toast.makeText(this,"PDF salvo",Toast.LENGTH_SHORT).show() }.onFailure { erro(it) }
    }
    private fun erro(t: Throwable) {
        AlertDialog.Builder(this).setTitle("Confira o cupom").setMessage(t.localizedMessage ?: "Falha ao ler ou gravar o PDF.").setPositiveButton("OK",null).show()
    }
    private fun importar(uri: Uri) {
        tela.removeAllViews(); titulo("Lendo cupom…")
        Thread {
            val resultado = runCatching {
                val texto = requireNotNull(contentResolver.openInputStream(uri)).use { stream ->
                    PDDocument.load(stream).use { pdf -> PDFTextStripper().apply { sortByPosition=true }.getText(pdf) }
                }
                require(texto.isNotBlank()) { "Este PDF não tem texto selecionável. Escolha o PDF original do iFood." }
                val r = IfoodReceiptParser.parse(texto)
                require(r.number != null && r.items.isNotEmpty()) { "Formato de pedido não reconhecido. Confira o PDF de origem." }
                val notas = Regex("""(?ims)^\s*Observação\s*$\s*(.*)""").find(texto)?.groupValues?.get(1)?.trim().orEmpty()
                Triple(r.number,modelo(r,notas),r.warnings)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                resultado.onSuccess { (id,texto,avisos) ->
                    numero=requireNotNull(id); revisar(texto)
                    if (avisos.isNotEmpty()) erro(IllegalArgumentException(avisos.joinToString("\n")))
                }.onFailure { inicio(); erro(it) }
            }
        }.start()
    }
    private fun revisar(t: String) {
        arquivo=null; tela.removeAllViews(); titulo("Conferir pedido $numero")
        editor=EditText(this).apply { setText(t); textSize=16f; gravity=android.view.Gravity.TOP }
        tela.addView(editor)
        botao("Gerar PDF de 80 mm") {
            val destino=File(pasta,"Pedido-$numero.pdf")
            if (destino.exists()) AlertDialog.Builder(this).setMessage("Já existe um cupom para este pedido.")
                .setPositiveButton("Abrir salvo") { _,_-> pronto(destino) }
                .setNeutralButton("Substituir") { _,_-> salvar(destino) }.setNegativeButton("Voltar",null).show()
            else salvar(destino)
        }
    }
    private fun salvar(destino: File) {
        runCatching {
            val t=editor.text.toString().trim()
            require(t.isNotEmpty()) { "O comprovante está vazio." }
            val tmp=File.createTempFile("cupom-", ".tmp",pasta)
            try { gerarPdf(t,tmp); android.system.Os.rename(tmp.path,destino.path) } finally { tmp.delete() }
            pronto(destino)
        }.onFailure { erro(it) }
    }
    private fun pronto(pdf: File) {
        arquivo=pdf; tela.removeAllViews(); titulo(pdf.nameWithoutExtension.replace('-',' '))
        val uri=FileProvider.getUriForFile(this,"$packageName.cupons",pdf)
        botao("Abrir PDF para imprimir") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri,"application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)) }.onFailure { erro(it) }
        }
        botao("Compartilhar PDF") {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM,uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),"Compartilhar cupom"))
        }
        botao("Salvar PDF no celular") { startActivityForResult(Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE).setType("application/pdf").putExtra(Intent.EXTRA_TITLE,pdf.name),2) }
        botao("Voltar aos cupons") { inicio() }
    }
}
