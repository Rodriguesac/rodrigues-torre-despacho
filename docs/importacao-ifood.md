# Importação de pedidos iFood — Gestor de Pedidos

## Fluxo obrigatório
- Receber PDF pelo compartilhamento Android (ACTION_SEND, application/pdf), e pelo seletor de arquivos (ACTION_OPEN_DOCUMENT).
- Extrair texto localmente do PDF; não enviar documentos de clientes a servidores externos. Para PDF sem texto ou formato desconhecido, exibir revisão manual em vez de inventar campos.
- Interpretar o pedido em dados estruturados; mostrar uma prévia editável e avisos de inconsistência antes de salvar.
- Impedir duplicação por loja, origem e identificador do pedido, com confirmação para reimpressão. Importar não equivale a aceitar/despachar no iFood.
- Após confirmação, gerar comprovante PDF vetorial, texto selecionável, largura 80 mm, altura automática, e imprimir/compartilhar. Suportar reimpressão.
- Não depender do ChatGPT nem de API de IA para o formato conhecido.

## Padrão Rodrigues Açaí e Cia
Cabeçalho com logo oficial, moldura discreta com cantos arredondados, preto e branco; COMPROVANTE DE PEDIDO; Feito via iFood | Pedido XXXX; data/hora de origem; cliente, telefone com localizador uma única vez, endereço e referência. Produtos destacados (base, recipiente, quantidade, valor); cobertura, leite condensado, leite em pó ou composto, ovomaltine, paçoca, outros acompanhamentos, frutas por último, adicionais pagos depois das frutas com +mais e valor. Exibir total de cada item quando calculável. Colher separada como instrução de preparo quando houver. Não exibir a expressão entrega própria, previsão de entrega ou rótulo localizador no comprovante; manter dados de origem quando úteis para operação. Instruções de descartáveis ficam na comanda operacional, não no comprovante. Cupom genérico com valor sem rótulo de financiamento; guardar origem do subsídio no registro financeiro. Manter taxa de serviço e entrega quando necessárias à conciliação. Valor efetivamente pago em destaque, método de pagamento fiel ao documento. Exibir NÃO COBRAR DO CLIENTE somente quando pagamento online estiver explícito. Rodapé com QR de https://rodriguesacaiecia.web.app e COMPROVANTE NÃO FISCAL. Omitir campos vazios; não incluir CPF no comprovante não fiscal por padrão; guardar observação fiscal com acesso restrito se necessário.

## Critérios de aprovação
- PDF de texto com itens quebrados em várias linhas; complementos gratuitos e pagos; vários produtos; telefone com localizador já presente ou separado; descontos, taxas, cartão, Pix e pagamento na entrega; PDF malformado; pedido repetido.
- A soma de itens, taxas e descontos não deve substituir os valores oficiais do documento. Divergências devem ser sinalizadas.
- Testar compartilhamento real pelo Android, geração da página térmica, impressão e reimpressão, inclusive sem conexão.
- Não versionar cupons reais, nomes, telefones, endereços ou CPF em repositório público. Usar dados fictícios em fixtures.
- A etapa de importação, renderização PDF e impressão Android ainda requer integração e teste; este documento não representa APK publicado.
