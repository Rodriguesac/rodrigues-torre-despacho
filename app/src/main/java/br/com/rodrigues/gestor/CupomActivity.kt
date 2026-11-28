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
    private var conversa: String? = null
    private var entrada: EditText? = null
    private var numero = ""
    private var arquivo: File? = null
    private var saldo = 0L
    private var incluir: CheckBox? = null
    private val config by lazy { getSharedPreferences("pix", MODE_PRIVATE) }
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
        conversa = state?.getString("conversa")
        val antigo = state?.getString("arquivo")?.let { File(pasta,it) }
        if (antigo?.isFile == true) pronto(antigo)
        else if (state?.containsKey("texto") == true) {
            numero = state.getString("numero").orEmpty()
            saldo = state.getLong("saldo")
            revisar(state.getString("texto").orEmpty())
            incluir?.isChecked = state.getBoolean("incluir")
        } else if (state?.containsKey("entrada") == true) abrirConversa(state.getString("entrada").orEmpty())
        else {
            inicio()
            if (intent.action == Intent.ACTION_SEND && intent.type == "text/plain") abrirConversa(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty())
            else if (intent.action == Intent.ACTION_SEND)
                intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let(::importar)
        }
    }
    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("conversa", conversa)
        entrada?.takeIf { it.parent != null }?.let { out.putString("entrada", it.text.toString().take(40000)) }
        arquivo?.let { out.putString("arquivo",it.name) }
        if (::editor.isInitialized && editor.parent != null) {
            out.putLong("saldo", saldo); out.putBoolean("incluir", incluir?.isChecked == true)
            out.putString("texto",editor.text.toString()); out.putString("numero",numero)
        }
    }
    private fun titulo(t: String) { tela.addView(TextView(this).apply { text=t; textSize=23f }) }
    private fun botao(t: String, acao: ()->Unit) {
        tela.addView(Button(this).apply { text=t; isAllCaps=false; setOnClickListener { acao() } })
    }
    private fun inicio() {
        arquivo=null; tela.removeAllViews()
        tela.addView(ImageView(this).apply { setImageResource(R.drawable.rodrigues); contentDescription="Rodrigues Açaí e Cia" }, -1, (82*resources.displayMetrics.density).toInt())
        conversa=null; entrada=null
        titulo("Gestor de pedidos")
        botao("Montar pedido do WhatsApp") { abrirConversa("") }
        botao("Configurar Pix da loja") { configurarPix() }
        botao("Importar PDF do iFood") {
            startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf").addCategory(Intent.CATEGORY_OPENABLE),1)
        }
        pasta.listFiles()?.filter { it.extension=="pdf" }?.sortedByDescending { it.lastModified() }?.forEach {
            botao(it.nameWithoutExtension.replace('-',' ')) { pronto(it) }
        }
    }
    private fun abrirConversa(inicial: String) {
        arquivo=null; tela.removeAllViews(); titulo("Conversa do WhatsApp")
        val campo=EditText(this).apply {
            hint="Cole a conversa, incluindo as mensagens da loja e do cliente"
            minLines=7; gravity=android.view.Gravity.TOP
            setText(inicial)
        }
        entrada=campo; tela.addView(campo)
        botao("Montar pedido") {
            val original=campo.text.toString().trim()
            if(original.isBlank() || original.length>40000) {
                campo.error="Cole de 1 a 40.000 caracteres por pedido."
            } else {
                conversa=original
                // Mantém o mesmo arquivo para reimportações da mesma conversa.
                val bytes=java.security.MessageDigest.getInstance("SHA-256").digest(original.toByteArray())
                numero="WA-"+bytes.take(6).joinToString("") { "%02x".format(it) }
                saldo=0
                revisar(br.com.rodrigues.gestor.importacao.Conversa.montar(original))
            }
        }
        botao("Voltar") { inicio() }
    }
    private fun configurarPix() {
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(32,16,32,0) }
        val chave = EditText(this).apply { hint = "Chave Pix"; setSingleLine(); setText(config.getString("chave","")) }
        val titular = EditText(this).apply { hint = "Nome do recebedor"; setSingleLine(); setText(config.getString("titular","")) }
        form.addView(chave); form.addView(titular)
        val janela = AlertDialog.Builder(this).setTitle("Pix da loja").setView(form)
            .setNegativeButton("Cancelar", null).setPositiveButton("Salvar",null).create()
        janela.show()
        janela.getButton(-1).setOnClickListener {
            val k = chave.text.toString().trim()
            if (!Pix.chaveValida(k)) chave.error="Confira a chave. Telefone com +55 e DDD."
            else if (Pix.nome(titular.text.toString()).isBlank()) titular.error="Informe o nome do recebedor"
            else { config.edit().putString("chave",k).putString("titular",titular.text.toString()).apply(); janela.dismiss() }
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
                val metodo = r.paymentMethod.orEmpty()
                val permitido = Regex("""(?i)\b(pix|dinheiro|d[ée]bito|cr[ée]dito|visa|mastercard|elo)\b""").containsMatchIn(metodo.replace('_',' '))
                val total = r.reportedSubtotal ?: 0L
                val pendente = permitido && !r.paidOnline && r.warnings.isEmpty() && r.paidAmount == total
                Pair(Triple(r.number,modelo(r,notas),r.warnings), if (pendente) total else 0L)
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                resultado.onSuccess { (dados, valor) ->
                    val (id,texto,avisos) = dados
                    saldo = valor
                    numero=requireNotNull(id); revisar(texto)
                    if (avisos.isNotEmpty()) erro(IllegalArgumentException(avisos.joinToString("\n")))
                }.onFailure { inicio(); erro(it) }
            }
        }.start()
    }
    private fun revisar(t: String) {
        arquivo=null; tela.removeAllViews()
        titulo(if(conversa!=null) "Conferir pedido do WhatsApp" else "Conferir pedido $numero")
        conversa?.let { original ->
            botao("Consultar conversa original") {
                AlertDialog.Builder(this).setTitle("Conversa original").setMessage(original)
                    .setPositiveButton("Voltar ao pedido",null).show()
            }
        }
        editor=EditText(this).apply { setText(t); textSize=16f; gravity=android.view.Gravity.TOP }
        tela.addView(editor)
        incluir = null
        if (saldo > 0) {
            val fmt = java.text.NumberFormat.getCurrencyInstance(java.util.Locale("pt","BR"))
            val valor = fmt.format(java.math.BigDecimal.valueOf(saldo,2))
            incluir = CheckBox(this).apply { text="Ainda falta receber $valor. Incluir QR Code Pix." }
            tela.addView(incluir)
            botao("Configurar Pix da loja") { configurarPix() }
        }
        if(conversa!=null) botao("Voltar à conversa") { abrirConversa(conversa.orEmpty()) }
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
            val pix = if (saldo > 0 && incluir?.isChecked == true) {
                val chave = config.getString("chave","").orEmpty()
                require(chave.isNotEmpty()) { "Configure a chave Pix da loja antes de gerar o QR Code." }
                val total = Regex("""(?im)^TOTAL DO PEDIDO\s+R\$\s*([\d.]+,\d{2})\s*$""").findAll(t).toList().singleOrNull()
                val editado = total?.groupValues?.get(1)?.filter { it.isDigit() }?.toLongOrNull()
                require(editado == saldo && !Regex("""(?i)total pago|não cobrar|pago via""").containsMatchIn(t)) { "O total ou o pagamento foi alterado. Confira o valor e desmarque a cobrança Pix." }
                Pix.codigo(chave,config.getString("titular","").orEmpty(),saldo,numero)
            } else null
            val logo = resources.openRawResource(R.drawable.cupom_logo).use { it.readBytes() }
            val tmp=File.createTempFile("cupom-", ".tmp",pasta)
            try { gerarPdf(t,tmp,logo,pix,saldo); android.system.Os.rename(tmp.path,destino.path) } finally { tmp.delete() }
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
