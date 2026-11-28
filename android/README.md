# NeuroSense · app Android + Galaxy Watch

App nativo (Kotlin + Jetpack Compose) para **monitorar e procurar padrões**: o relógio lê o corpo,
o celular mostra tudo ao vivo em uma tela só, e o app cruza as leituras com o que você come, faz,
onde está, o horário, o sono e os remédios para levantar **hipóteses** do que antecede um déjà vu,
uma quase convulsão ou outro sintoma. Não diagnostica e não emite alerta de emergência.

Dois módulos, mesmo `applicationId` (`br.com.neurosense`):

| Módulo | O que é |
|---|---|
| `app/` | App do celular: tela inicial, registros, motor de correlação |
| `wear/` | App do Galaxy Watch 8 (Wear OS): lê os sensores, mostra na tela do relógio e envia ao celular |

## Tela inicial (v0.6.0)

Tudo em quadrados de 3 colunas (`ui/HomeGrid.kt`). Ordem: cabeçalho ("Olá, nome") → **linha de cima**
(Batimentos ao vivo, que abre "Seu corpo agora"; Perfil com nome, idade e altura, que abre o cadastro;
Ajustes, a engrenagem) → botão "Estou sentindo algo" → faixa de sincronização → **menu**: Remédios, Sintomas,
Seu dia, Alimentação, Rotina, Hoje (linha do tempo), Padrões, 14 dias, Agente, Oxigênio, Sono e Passos.
Cada quadrado mostra um resumo que se atualiza sozinho e abre uma página para ver, preencher e salvar.
Paleta calma (azul-petróleo, verde-água, coral suave, fundo em degradê claro), validada para daltonismo.

O que cada página nova faz (`ui/CarePages.kt`, `ui/EpisodeForm.kt`):

- **Remédios**: além dos horários cadastrados, "Passei mal e tomei outro remédio" registra o remédio extra
  (qual, quanto, por quê). Entra na linha do tempo e nos padrões (`EntryKind.MED`). O app só registra.
- **Sintomas / Estou sentindo algo**: o formulário aceita **sintoma novo** (fica na lista para os próximos
  registros; some da lista em Ajustes) e o remédio extra tomado por causa do episódio.
- **Seu dia** (`data/Diary.kt`): a pessoa escreve como foi o dia e o relato fica guardado só no celular.
  Com o agente online ligado, um **ouvinte** responde em poucas frases: só escuta e registra, não opina,
  não diagnostica, não fala de remédio, e só menciona cuidados amplamente reconhecidos como saudáveis
  (e acolhe a fé da pessoa se ela mesma trouxer o assunto). Ele mantém anotações sobre a pessoa, que vão
  junto nos relatos seguintes; a pessoa lê e apaga essas anotações quando quiser. Não é psicólogo.
  Regras do ouvinte em `ListenerConfig` (`agent/Agent.kt`), com teste.
- **Ajustes**: modo do aviso, "Funcionar com a tela fechada", cadastro, Health Connect, simulação, agente e sintomas criados.

### Novidades da v0.6.0 (celulares Android, inclusive Xiaomi/POCO, + Galaxy Watch 8)

- **Variabilidade cardíaca (HRV) ao vivo** (`shared/.../Hrv.kt`, `HrvEngine`, com testes): o relógio lê o intervalo
  entre batidas pelo sensor do sistema e, se ele não entregar, pelo Samsung Health Sensor SDK (`HEART_RATE_CONTINUOUS`,
  `IBI_LIST`). Só entram intervalos com status 0 (normal) e entre 30 e 200 bpm; batida perdida não infla o valor.
  Com a tela apagada a Samsung entrega em lote, e o app já pede `flush()`.
- **Relógio fora do pulso** (`TYPE_LOW_LATENCY_OFFBODY_DETECT`): ao tirar o relógio, a leitura e os avisos pausam e a
  tela diz "Fora do pulso · leitura pausada" (no celular também). Evita repetir o último batimento com o relógio na mesa.
- **Lugar pelo GPS** (`data/Places.kt`, `live/AutoPlace.kt`, com testes): opcional e desligado. Toque no nome do lugar
  estando nele e o app aprende onde fica (raio de 150 m). Depois marca chegada e saída ("Outro lugar") ao abrir o app e
  ao registrar um episódio. **Sem rastreamento em segundo plano**; só o nome do lugar é gravado e usado nos padrões, e as
  coordenadas ficam no celular (nunca vão ao agente online). "Esquecer as posições aprendidas" apaga tudo.
- **Ditado por voz** ("Falar em vez de digitar") em "Seu dia" e na anotação do episódio, pelo reconhecimento de voz do
  próprio celular.
- **Funcionar com a tela fechada** (Ajustes): leva à liberação da economia de bateria e, em Xiaomi/POCO, ao "Início
  automático". Sem isso o sistema fecha o app e as leituras do relógio e o lembrete de remédio podem falhar.

### Agente online (opcional, `agent/`)

Vem **desligado**. Ligado (com consentimento na tela), ao tocar em "Analisar agora" o app envia um resumo em
texto ao **Claude** (SDK oficial `com.anthropic:anthropic-java`, modelo `claude-opus-5-5`) e ao **Gemini**
(REST, modelo editável na tela), mostra as duas análises e pede ao Claude o cruzamento das duas. A conclusão
fica guardada e vai junto na análise seguinte (é assim que ele "aprende"). O resumo (`AgentSummary`, com
teste) nunca leva o nome nem as leituras brutas do relógio; a tela mostra o texto exato antes do envio.

- Precisa de **chave de API** de cada serviço (console.anthropic.com e aistudio.google.com). O login dos
  aplicativos Claude/Gemini não serve para isso. O uso é cobrado na conta da pessoa.
- As chaves ficam nas preferências privadas do app (sem criptografia extra; backup do Android desligado).
- O prompt proíbe diagnóstico e orientação sobre remédios. As respostas são hipóteses.
- Testado só com chaves falsas (os dois serviços recusaram e o app mostrou o erro). **Nenhuma análise real
  foi feita**; o recurso de modelo alternativo em caso de recusa (`fallbacks`) também não foi testado.
- O SDK deixa o APK de depuração com cerca de 75 MB.

## Painéis (detalhe)

| Painel | O que mostra |
|---|---|
| Menu em quadrados (`ui/HomeGrid.kt`) | Descrito em "Tela inicial" acima: linha de cima (Batimentos, Perfil, Ajustes) e 12 quadrados, cada um com um resumo que se atualiza sozinho e uma página própria |
| Sinais de alerta (dentro de "Seu corpo agora") | **Suor (EDA)**, **temperatura da pele**, **tremor** e **tensão**, cada um comparado com os seus últimos minutos e marcado como normal / alterado. Dois ou mais alterados juntos, com o corpo parado: o celular **apita e vibra** e o relógio vibra. Contagem de avisos, "Foi alarme falso" e "Testar o aviso sonoro" |
| Seu corpo agora | Batimento ao vivo (coração no ritmo), estado (calmo / equilibrado / ativado / muito ativado / em movimento), barra de **tensão do corpo** 0–100, traçado dos últimos 5 min, movimento, variação em 5 min, SpO₂, HRV e os motivos da leitura. Botão "Estou sentindo algo" |
| Linha do tempo | O dia de 0h a 24h: batimento por minuto, faixa de tensão, episódios e o que foi comido/feito. Toque para ler um horário |
| Remédios | Horários, marcar dose, adesão de 7 dias, lembrete por notificação |
| Contexto | Um toque registra onde está, o que comeu/bebeu e hábitos/situações (com "há 30 min / 1 h / 2 h") |
| Padrões observados | Fatores que aparecem junto dos episódios mais ou menos que o esperado, o estado do corpo nos 30 min antes dos episódios e a reação do corpo a cada alimento |
| Últimos 14 dias | Estável / atenção / instável, comparando com o seu normal |
| Registros | Episódios, com exportação CSV (leitura do relógio + contexto das 6 h antes) |

## Como os números são calculados

- **Seu normal** (`data/Body.kt`): repouso = percentil 10 do batimento em minutos parados dos últimos
  7 dias; enquanto não há 2 h de dados, usa o repouso do Health Connect ou uma referência provisória.
- **Ativação** = quanto o batimento está acima do repouso (0–100).
- **Tensão do corpo** = a ativação que o movimento **não** explica (batimento alto parado conta;
  batimento alto andando quase não conta). Soma bônus por subida rápida (+15 bpm em 5 min parado) e por
  HRV 30% abaixo do habitual.
- **Padrões** (`data/Correlation.kt`): o período (até 60 dias) é dividido em horas. Para cada fator, compara
  a fração dos episódios que caiu nas horas "com o fator" com a fração do tempo que essas horas representam
  (teste binomial). Janelas: comida 6 h, hábito 24 h, lugar até o próximo lugar (máx. 12 h), sono < 6 h no
  dia, dia com remédio esquecido, tensão ≥ 50 na hora anterior, e 4 faixas de horário. Precisa de 3+
  episódios. "Padrão provável" = 3+ episódios com o fator e p < 0,05; "possível" = 2+ e p < 0,20.
- **Reação a alimentos**: tensão média de 15 a 120 min depois menos a dos 60 min antes, com 3+ registros.

- **Sinais coincidindo** (`data/Aura.kt`): compara os últimos 30 s com a mediana de 1,5 a 10 min atrás.
  Suor = condutância da pele 25% acima; pele = 0,4 °C mais quente ou mais fria; tremor = índice ≥ 12 e
  2,5× a referência, sem movimento amplo; tensão ≥ 45 parado. Com 2+ sinais juntos por 15 s o app avisa,
  no máximo uma vez a cada 10 min. Em exercício não avisa (suor e calor são esperados). Sem os sensores de
  pele, usa só tremor e tensão. **Esses limiares são pontos de partida, não valores clínicos**: ajuste em
  `AuraConfig` depois de alguns episódios reais (os sinais da hora ficam gravados em cada episódio).
- **Tremor** (relógio): energia do acelerômetro (50 Hz) na faixa de 3 a 12 Hz em janelas de 2 s, valendo
  mais quando a oscilação é ritmada. 0–100.

Todos os limiares ficam em `BodyConfig`, `AuraConfig`, `CorrelationConfig` e `StabilityConfig`. São
hipóteses para levar ao médico, não causas confirmadas. O aviso descreve o que os sensores mostram; não
afirma que uma crise vai acontecer, pode falhar e pode tocar à toa.

## De onde vêm as leituras

1. **App do relógio (`wear/`)**: batimento (~1/s), movimento (acelerômetro) e, se o relógio expuser o
   intervalo entre batidas, HRV. Envia ao celular a cada 2 s pela Data Layer; sem celular por perto guarda
   um resumo a cada 10 s (até 12 h) e descarrega depois. O botão **Senti algo** marca o instante exato e
   cria no celular um registro para completar depois. Também mede **tremor** pelo acelerômetro e, com a
   biblioteca da Samsung instalada, **suor (EDA)** e **temperatura da pele** (ver abaixo).
2. **Health Connect** (Samsung Health): sono, passos, repouso, HRV, SpO₂ e batimentos dos períodos em que
   o app do relógio não estava rodando.
3. **Relógio BLE antigo (GS11 Mini)**: continua funcionando se estiver pareado.

Tudo fica só no celular (`filesDir`): JSON para registros, um CSV por dia em `sensor/` para as leituras
(120 dias). Backup do Android desligado.

## Compilar e instalar

```powershell
cd android
.\gradlew.bat :app:testDebugUnitTest          # testes dos motores
.\gradlew.bat :app:assembleDebug :wear:assembleDebug

# celular (cabo USB ou depuração sem fio)
adb -s <serial-do-celular> install -r app\build\outputs\apk\debug\app-debug.apk

# Galaxy Watch 8: Configurações > Sobre o relógio > Software > toque 7x em "Versão do software";
# depois Opções do desenvolvedor > Depuração ADB + Depuração sem fio > Parear novo dispositivo
adb pair <ip-do-relogio>:<porta-de-pareamento>      # digita o código mostrado no relógio
adb connect <ip-do-relogio>:<porta>
adb -s <ip-do-relogio>:<porta> install -r wear\build\outputs\apk\debug\wear-debug.apk
```

Os dois APKs precisam ser gerados **no mesmo computador** (mesma chave de assinatura debug), senão
relógio e celular não conversam.

No relógio: abra **NeuroSense**, permita ler os batimentos e deixe em "Iniciar". No celular a tela
inicial passa a mostrar "Ao vivo · Galaxy Watch". Sem o relógio, use "Ver simulação da tela ao vivo"
(dados simulados, nunca gravados).

### Ligar o sensor de suor (EDA) e a temperatura da pele

Esses dois sensores só são entregues pelo **Samsung Health Sensor SDK** (EDA: Galaxy Watch 8 ou mais novo).

1. Baixe o SDK em <https://developer.samsung.com/health/sensor/overview.html> (pede conta Samsung) e copie
   `samsung-health-sensor-api.aar` para `android/wear/libs/`.
2. Recompile e reinstale o app do relógio (`:wear:assembleDebug`).
3. No relógio: Configurações > Apps > **Health Sensor Service** (em versões antigas, Health Platform) >
   toque umas 10 vezes no título > **Developer mode** > aceite os termos e ligue. Sem isso a Samsung
   bloqueia apps não cadastrados como parceiros (erro `SDK_POLICY_ERROR`).
4. Abra o NeuroSense no relógio e aceite as permissões novas.

O celular mostra o que o relógio informa ("suor: lendo · pele: lendo" ou o motivo de não ler). O código
(`wear/.../SamsungSensors.kt`) chama a biblioteca por reflexão, por isso o app compila com ou sem o arquivo.

Requisitos: JDK 17+ e Android SDK (`local.properties` aponta para `C:\AndroidSdk`).
Versões: AGP 9.1.0, Gradle 9.3.1, Kotlin/Compose plugin 2.2.21, compileSdk 36, minSdk 28 (celular) / 30 (relógio).

## Limites conhecidos e próximos passos

- O app do relógio ainda **não foi testado em um Galaxy Watch 8 real** (compila; falta instalar e validar
  permissão de batimentos no Wear OS 6, consumo de bateria e se o sensor de intervalo entre batidas existe).
- A leitura de **suor (EDA) e temperatura da pele foi escrita pela documentação da Samsung e nunca rodou**:
  não havia relógio nem a biblioteca para compilar contra ela. Espere ajustes no primeiro teste real
  (nomes de método, permissões, unidade do EDA, atraso das leituras com a tela apagada).
- O índice de tremor e todos os limiares do aviso ainda não foram calibrados com dados reais.
- **Relógio sem o celular:** continua lendo, guarda até 12 h de leituras e o botão "Senti algo", e (desde a
  v0.4.1) **detecta e avisa sozinho** com os mesmos motores (`android/shared/src`, compilados nos dois apps).
  Usa o "seu normal" que o celular enviou por último. Sem o celular não há remédios, contexto, padrões nem
  tela completa; a instalação e a primeira sincronização precisam do celular. Não testado em relógio real.
- **Modo do aviso** (`AlarmMode`): som e vibração, só som, só vibração ou silencioso (só na tela). Escolhido
  no celular ("Como avisar…") ou no relógio (botão "Aviso: …"); um lado atualiza o outro.
- Emulador do relógio para ver a tela: AVD `Relogio_Wear_OS_5` (sem sensores reais nem pareamento com o celular).
- Lugar é marcado por toque; localização automática (GPS) não foi incluída.
- Números de emergência e contato de confiança: ainda não incluídos.
