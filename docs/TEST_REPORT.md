# Relatório de testes — KineTrace Mocap 1.0.6

Data: 2026-12-17 (1.0.6; seções anteriores de 2026-12-11). Todos os resultados abaixo foram obtidos executando de fato os testes
(nenhum resultado é estimado). Ambientes:

- **JVM** (motor `:mocap-core`): OpenJDK 21, Linux x86_64.
- **Android** (testes instrumentados e uso manual): emulador Android 11 (API 30, x86_64) **sem
  aceleração de hardware** (CPU emulada por software, sem GPU para inferência). É ~50–100× mais lento
  que um celular real; por isso os testes de IA no aparelho usam poucos quadros.
- **Validação externa**: Khronos glTF-Validator 2.x (npm) e Blender 5.3 (`bpy`).

## 1. Dados reais usados

| Fonte | Conteúdo | Uso |
|---|---|---|
| `openpose/examples/media/video.avi` (CMU, GitHub) | rua movimentada, 2 pessoas abraçadas, de costas | caso difícil: oclusão, troca E/D |
| `intel-iot-devkit/sample-videos/people-detection.mp4` | várias pessoas atravessando um corredor, câmera alta inclinada, lente grande-angular, 12 fps | chão/inclinação, caminhada, lacunas |
| `intel-iot-devkit/sample-videos/face-demographics-walking.mp4` | pessoa caminhando em direção à câmera, pés saindo do quadro | profundidade, oclusão dos pés |
| `mediapipe-assets/pose.jpg` → vídeo estático de 2 s | pose do guerreiro (yoga) | ângulos anatômicos, mãos |
| `mediapipe-assets/{fist,victory,pointing_up,thumb_up}.jpg` | mãos reais | flexão dos dedos |

As capturas `.ktcap` desses vídeos foram geradas com **os mesmos modelos `.task` do APK** pela
ferramenta `tools/extract_capture.py` (mesma lógica de recorte das mãos do app) e ficam em
`core/src/test/resources/fixtures/`.

## 2. Motor (JVM) — `./gradlew :mocap-core:test` → **73 testes, 0 falhas** (1 opcional ignorado sem as capturas do usuário)

| Classe | Testes | O que verifica |
|---|---|---|
| MathTest | 9 | quaternions, matrizes, Euler ZXY/XYZ (ida e volta), bases, autovetores |
| FilteringTest | 6 | One-Euro (sem atraso; transparente em movimento rápido, forte em repouso), Hampel, lacunas, quaternions |
| InverseKinematicsTest | 3 | IK 2 ossos: 2000 casos aleatórios com erro < 1e-6 m; alvo inalcançável; polo |
| CaptureIOTest | 4 | formato binário, arquivo truncado, fixtures reais, ROI das mãos |
| VideoHelpersTest | 6 | YUV→RGB (BT.709, I420/NV12/P010), rotação 0/90/180/270, amostragem de fps 24–120→30, trecho |
| SyntheticReconstructionTest | 5 | precisão contra *ground truth* exato (ver §3) |
| RealVideoReconstructionTest | 6 | 4 vídeos reais: sem NaN, proporções humanas, continuidade, pés no chão, foot locking, inclinação, pose do guerreiro, clipe de 2 quadros apoiado no chão |
| HandReconstructionTest | 1 | flexão dos dedos em 4 gestos reais, mão esquerda e direita |
| ExportTest | 9 | BVH ida e volta, Euler contínuo, GLB, FBX, CSV, JSON, persistência, malha |
| EditorTimelineTest + SubClipTest | 9 | rotação com propagação, IK, suavizar, remover tremores, corrigir anomalias, interpolar, reverter, desfazer/refazer, timeline, poses-chave, sub-clipe |
| LongVideoPerformanceTest | 1 | vídeo de 10 min (18 000 quadros) |

## 3. Precisão da reconstrução 3D (dados sintéticos com resposta exata)

Esqueleto conhecido andando com passos plantados (IK), câmera a 1,60 m com 15° de inclinação, FOV 69°,
landmarks projetados no formato MediaPipe.

| Cenário | Erro médio por articulação (relativo ao quadril) | Erro absoluto | Inclinação estimada | Altura da câmera |
|---|---|---|---|---|
| landmarks exatos | **1,5 cm** | 4,4 cm | 15,9° (real 15°) | 1,67 m (real 1,60) |
| ruído 1,5 cm 3D + 2 px | **1,6 cm** | 3,8 cm | 15,8° | 1,66 m |
| caminho em linha reta (chão não observável) | — | — | 15,0° pela postura | — |

Ângulo do joelho ao longo do ciclo de marcha: RMSE **3,9°** com ruído (1,5° sem suavização e sem ruído).
Comprimentos de osso recuperados com erro < 2 cm e constantes ao longo do clipe.

## 4. Vídeos reais (pipeline completo)

| Vídeo | Inclinação da câmera | Deslizamento dos pés (antes → depois do foot locking) | p99 velocidade angular |
|---|---|---|---|
| people-detection (câmera alta) | 10,5° (ajuste do chão) | 0,67 → < 0,02 m/s | 9,2 rad/s |
| face-demographics (vindo à câmera) | 10,5° | 0,31 → < 0,02 m/s | < 20 rad/s |
| openpose (rua, abraço) | 6,7° (postura) | 0,46 → 0,003 m/s | 17,3 rad/s (após correção de trocas E/D e picos) |
| pose do guerreiro | — | — | 6,4 rad/s |

Pose do guerreiro reconstruída: joelhos 100° (frente) e 155° (trás), cotovelos 168°/154°, braços
horizontais (componente vertical 0,00–0,01) e opostos.

Mãos (fotos reais, ambas as mãos): punho ≈ 220–260° de flexão total nos 4 dedos; "vitória" indicador e
médio ≈ 50°, anelar e mínimo ≈ 180°; "apontando" indicador ≈ 49°, demais ≈ 230°; "joinha" polegar 43°,
demais > 200°.

Problemas encontrados e corrigidos durante os testes: inclinação não estimada em trajetória reta
(adicionada estimativa pela postura); Hampel fraco em tendências (versão com detrending); suavização de
rotação atenuando o joelho (filtro adaptativo); contatos não detectados em vídeos de 12 fps com
câmera alta (chão local); trocas E/D do modelo em pessoas de costas; picos de torção (limite
anatômico + reparo de picos); dedos "estalando" com detecções esporádicas.

## 5. Exportação — validação externa

```
glTF-Validator: people-detection.glb errors=0 warnings=0 | animations=1 skins=true vertices=5824 triangles=9408
glTF-Validator: warrior.glb          errors=0 warnings=0 | animations=1 skins=true
glTF-Validator: GLB exportado NO APARELHO (emulador) errors=0 warnings=0

Blender 5.3 (importadores oficiais) — posição de cada osso comparada ao JSON de referência:
[OK] warrior.bvh  52 ossos, quadros 1–60   erro médio 0,000 cm, máx 0,001 cm
[OK] warrior.glb  52 ossos, malha com skin, quadros 0–59  erro 0,000 / 0,001 cm
[OK] warrior.fbx  52 ossos, quadros 1–60   erro 0,000 / 0,001 cm
[OK] people-detection.bvh 52 ossos, 538 quadros @12 fps  máx 0,017 cm
[OK] people-detection.glb / .fbx          máx 0,001 cm
```
### 1.0.6 — pés ancorados no chão (sem deslizar, sem flutuar) e rastreamento facial

**Pedido:** "melhore o anti deslizamento… se a pessoa não estiver se movendo deixar o esqueleto sem se
mover para os lados, mas se mover certificar se não está voando e deslizando" + "face tracking da boca,
olhos, sobrancelhas, olhos virando".

**Ancoragem (`FootLocker` reescrito, `GroundMetrics` novo).** Pé apoiado fica preso ao ponto onde pousou
(a raiz é corrigida pela média das âncoras, sem "vazamento"); a sola mais baixa apoiada fica em y = 0;
voos ≤ 0,8 s mantêm o arco (saltos), "voos" mais longos (falha da IA) são aterrados; afundar ou flutuar
é limitado depois da suavização. O detector de contato não aceita mais um pé a mais de 15 cm do chão.

| Clipe (`GroundingTest`) | deslize do pé apoiado | deriva da raiz parada | sola apoiada | quadros flutuando / abaixo do chão |
|---|---|---|---|---|
| dança no lugar (sintético) | 0,000 m/s | 0,0 cm/s | 0,3 cm | 0 / 0 — balanço do quadril 12,3 cm (real 12,0) |
| caminhada (sintético) | 0,004 m/s | 1,0 cm/s | 0,3 cm | contatos: precisão 0,98, revocação 0,95 |
| warrior / people-detection / face-demographics / openpose | ≤ 0,001 m/s | 0,0 cm/s | 0,2–1,2 cm | 0 / 0 |
| 2 capturas BVH do usuário (antes → depois) | 0,18 / 0,11 → 0,00 m/s | 14,5 / 11,2 → 0,0 cm/s | — | balanço do quadril preservado (12,6→12,5 e 13,2→13,3 cm), joelhos mudam 0,4° em média |

**Rosto.** Face Landmarker (52 blendshapes + matriz da cabeça) num recorte de 256 px em volta da cabeça
prevista pela pose; captura `.ktcap` v2 e clipe `.ktclip` v2 guardam o rosto (v1 continua legível).
Lacunas ≤ 0,4 s são interpoladas, mais longas relaxam para neutro; suavização por canal (piscadas e
mandíbula com janela curta). Esquerda/direita conferidas no vídeo real contra a geometria da íris
(correlação do olhar 0,72; piscada sem inversão).

- JVM (`FaceTrackingTest`, vídeo real `face-demographics-walking`, 732 quadros): rosto em 257 quadros;
  VMD com 4141 chaves de morph e o osso 両目; formato de captura ida-e-volta; lacunas.
- `VmdExportTest.faceMorphsAndGaze` (mmd-core, aplicado num modelo MMD real): 11 morphs encontrados pelo
  nome; olho esquerdo fechado → ウィンク = 1,0; olhar para a esquerda da pessoa gira os olhos para a
  esquerda do modelo (+X) no referencial da cabeça; boca aberta → あ.
- Android (emulador, CPU): `Vision.tracksTheFace` 4/4 rostos; valores iguais à referência Python no mesmo
  quadro (piscada 0,47/0,40 × 0,45/0,40; mandíbula 0,02 × 0,02). GPU indisponível → fallback CPU.
- Android, app completo (`EndToEnd.faceVideoToVmdMorphs`): vídeo → pose + rosto → captura v2 → reconstrução
  → clipe salvo → VMD: rosto em 6/6 quadros, cobertura 1,0, VMD com まばたき, あ e 両目 em Shift-JIS.
  Os dois testes usam um corte de 2 s do vídeo `face-demographics-walking`, mantido só localmente
  (`app/src/androidTest/assets/local/`, fora do git); sem ele são ignorados.

### 1.0.5 — cabeça virada e abaixada (correção da 1.0.4)

Relato do usuário com a 1.0.4: a cabeça continuava "inclinada". Medido no `jamal34.vmd` que ele exportou:
- a inclinação lateral tinha caído, mas a cabeça ficava **virada 40°** e **abaixada 25°** em relação ao
  peito, quase o tempo todo;
- a exportação VMD transmite a cabeça com fidelidade (diferença máxima de 0,08°, teste
  `headOrientationTransfers`), então o erro estava na reconstrução.

Comparando o mesmo vídeo processado pelos dois métodos:

| Método | Erro no vídeo do usuário |
|---|---|
| Orelhas (até a 1.0.3) | a linha entre as orelhas saía girada ~19° em torno do próprio meio |
| Eixo boca→olhos como "cima" inteiro (1.0.4) | a profundidade dos olhos em relação à boca, mal estimada, virava aceno e giro |

Correção (`JointSolver.headFrame`):
- para onde a cabeça aponta (giro e aceno) vem da linha meio das orelhas → nariz;
- a inclinação lateral vem só do eixo boca→olhos, perpendicular a essa direção (a profundidade dele é
  descartada).

No vídeo do usuário: giro 0,3°, aceno −4,0° e inclinação mediana de 4,3° em relação ao chão. O quadro 223
foi de 19,3° para 0,1°.

Testes (`NeckHeadTest`):
- linha das orelhas girada 18,4° → erro de 0,0°;
- olhos estimados 3 cm à frente → erro de 0,0°;
- giro real de 35° com inclinação de 20° → acompanhado (erro de 0,0°);
- os testes anteriores (flexão do pescoço, rosto à frente) continuam passando.

### 1.0.4 — cabeça inclinada para o lado; exportação VMD

**Cabeça.** Relato do usuário: a cabeça ficava sempre inclinada para um lado. Medido nas duas capturas dele:
- a cabeça ficava inclinada 19,0° e 19,8° (mediana) em relação ao peito, enquanto peito e quadril ficavam
  nivelados;
- girar e acenar com a cabeça estava normal.

Causa: a inclinação lateral vinha só da linha entre as orelhas. Uma orelha escondida (cabelo, ângulo) é
estimada mais baixa. Uma orelha 5 cm abaixo produz exatamente 18,4°, o que confere com as capturas.

Correção (`JointSolver.headFrame`):
- O eixo vertical da cabeça vai da boca aos olhos, sempre visíveis num vídeo de frente.
- Orelhas, olhos e boca juntos só definem para onde o rosto gira.

Testes (`NeckHeadTest.hiddenEarDoesNotTiltTheHead`):
- Orelha escondida: a inclinação passa de 18,4° para 0,0°.
- Os casos anteriores continuam passando: flexão de 45° com 0,0° de erro, rosto 8 cm à frente com o
  pescoço a 0,0°.

**Exportação VMD** (`VmdExporter`, sem Blender) para o MikuMikuDance e modelos MMD:
- Nomes de ossos padrão em Shift-JIS.
- Pose de repouso de referência em pose A.
- 30 qps por tempo, qualquer que seja a taxa do clipe.
- Começa no centro do palco.
- `上半身` com a rotação inteira do peito, para modelos com e sem `上半身2`.
- IK das pernas desligado no quadro 0, com os ossos de IK sobre os pés.

Validação (`mmd/core VmdExportTest`): capturas de vídeos reais reproduzidas no motor MMD do projeto.

| Modelo | Diferença em relação à captura |
|---|---|
| PMX com a pose de repouso padrão | 0,0° em braços, antebraços, coxas, canelas, pés, indicador e pescoço, nos 3 vídeos |
| PMD antigo com outra pose de repouso | só a diferença constante de repouso (braço 8,5°, antebraço 3,1°, pernas 2–4°) |

Outras verificações:
- O MMD Tools (Blender) lê o mesmo arquivo e obtém a mesma pose (diferença máxima de 0,00001 unidade).
- Um clipe de 60 qps gera o mesmo VMD que o de 30 qps (diferença de 0,0002).
- No Android (emulador API 30), o teste de ponta a ponta processa o vídeo warrior com MediaPipe e exporta os
  6 formatos. O VMD sai com 153 KB e os nomes em Shift-JIS (`OK (1 test)`).

### 1.0.3 — cabeça e pescoço projetados para frente

Relato do usuário: em todos os vídeos, a cabeça e o pescoço ficavam muito à frente. Medido no BVH
exportado do vídeo dele: o pescoço inclinava em média 44° para frente em relação ao chão (49° em relação
à parte alta da coluna), enquanto a própria cabeça ficava reta (-2°). Resultado: a cabeça ficava deslocada
cerca de 11 cm para frente, sem inclinar.

Causa: o osso do pescoço era apontado do meio dos ombros para o meio das orelhas. Essa direção depende da
profundidade estimada do rosto em relação aos ombros, a parte menos confiável da estimativa monocular.
Nos vídeos de teste o rosto vinha 3–6 cm à frente (pescoço a 8–17°); no vídeo do usuário, muito mais.

Correção (`JointSolver`):
- A orientação da cabeça continua vindo só dos pontos do rosto (orelhas e nariz). Eles ficam próximos
  entre si, então a disposição relativa é confiável.
- O pescoço passa a assumir 60% da rotação da cabeça em relação ao peito, como a coluna cervical, em vez
  de mirar as orelhas.

Testes novos (`NeckHeadTest`):
- Olhar para baixo de verdade (flexão de 45°): a cabeça acompanha, com erro de orientação de 0,0° e de
  posição de 0,8 cm.
- Rosto estimado 8 cm à frente com a cabeça reta: o pescoço fica a 0,0° e a cabeça no lugar certo. O
  método antigo inclinava o pescoço 26,6°.

Nos 4 vídeos reais de teste, o pescoço agora fica entre -4° e 6°. Todos os 61 testes passam.

### 1.0.1 — correção do FBX sem animação em leitores estritos

Relato do usuário: ao importar o FBX/BVH no **Prisma 3D** (Android), a animação não vinha. Reproduzido com
o **Assimp** (biblioteca de importação usada por muitos apps 3D): o FBX 1.0.0 era lido com
`Animations: 0` e o erro `FBX-Parser … expected compound scope` / `failed to read source object for
AnimationLayer->AnimationStack link`. Causa: o registro `AnimationLayer` era gravado sem bloco de filhos;
o Blender tolera, leitores estritos descartam a camada e toda a animação. Correções:
1. todo objeto do FBX passa a ter bloco de filhos (`AnimationLayer` com `Properties70`);
2. o FBX passa a incluir o **manequim com pele** (Geometry + Skin + 52 Clusters + BindPose, pose de
   ligação em T), como personagens do Mixamo — apps que aplicam animação só a modelos com pele mostram o
   corpo animado.

Resultado (`tools/validation/validate_assimp.sh`): FBX, GLB e BVH → `Animations: 1`, 52 canais; FBX com
malha e ossos de pele. Blender: ossos idênticos à referência (≤ 0,001 cm) e malha deformando junto
(renderizações de quadros diferentes conferidas). O Prisma 3D em si não pôde ser instalado neste ambiente.

BVH relido pelo parser próprio: erro máximo 0,17 mm. Unity/Unreal não puderam ser executados neste
ambiente; GLB e BVH seguem especificações abertas validadas acima; o FBX foi validado no Blender.

## 6. Android — testes instrumentados (`connectedDebugAndroidTest`) → **10 testes, 0 falhas**

Na 1.0.6 foram reexecutados `VisionInstrumentedTest` (3) e `EndToEnd.faceVideoToVmdMorphs`; os demais são da 1.0.5.

| Teste | Resultado no aparelho |
|---|---|
| EndToEnd.videoToAnimationToExports | vídeo → MediaCodec → Pose (lite) + 2 mãos → captura → reconstrução 3D → projeto salvo → 5 formatos exportados. 6/6 corpos, 12/12 mãos, envergadura 1,32 m. (1265 s na CPU emulada) |
| VideoPipeline.importsAndDecodesAllContainers | **MP4, MOV, MKV e WebM (VP9)** importados e decodificados por MediaCodec (10 quadros cada, sem fallback) |
| VideoPipeline.rotatedVideoIsDecodedUpright | vídeo com rotação 90° → quadros em retrato |
| VideoPipeline.trimRangeIsRespected | trecho 0,4–0,7 s respeitado |
| Vision.detectsBodyAndBothHands | 3/3 corpos, 6/6 mãos; largura dos ombros métrica plausível; GPU indisponível no emulador → fallback CPU automático confirmado |
| Vision.tracksTheFace (1.0.6) | 4/4 rostos; 52 pesos em 0..1, matriz da cabeça presente; valores iguais aos da referência Python |
| EndToEnd.faceVideoToVmdMorphs (1.0.6) | pipeline com rosto: 6/6 quadros, cobertura 1,0, morphs e 両目 no VMD |
| Vision.modelsArePackaged | 5 modelos (incl. face_landmarker) + licenças dentro do APK |
| Ui.homeSettingsLicensesNavigation | Início → Novo projeto (folha) → Configurações → Licenças |

Observação: a primeira execução do teste de UI falhou por *timeout* de foco do sistema (o app demorava
~13 s para abrir na CPU emulada). A biblioteca de ícones de 40 MB foi substituída pelos 11 ícones usados
e o teste foi corrigido (rolagem até o botão e "voltar" real); a reexecução passou.

## 7. Testes manuais no emulador (fluxos principais)

- Abrir vídeo via "Abrir com" (file:// e content:// da MediaStore), tela de configuração com prévia,
  metadados, trecho, fps, qualidade — OK.
- Processamento com progresso, estado de detecção, aceleração (GPU→CPU), cancelamento — OK.
- Área de animação: esqueleto, **modelo humano com skinning na GPU**, chão, trajetória, contatos, câmera;
  vistas; reprodução (avança e repete); quadro a quadro; **comparação com o vídeo original com landmarks
  2D sincronizados**; seleção de articulação por toque; **IK** (mão +20 cm) com keyframe na timeline;
  desfazer; exportar GLB → compartilhar (folha do sistema) e **Salvar em… (Downloads, 385 KB)**; aba
  Análise — OK.
- Erros encontrados e corrigidos: texto escuro sem `Surface`; ícones da barra de status; `SurfaceView`
  ocultando a barra superior (trocado por `TextureView` + EGL próprio); imagem esticada ao
  redimensionar; câmera "seguir" atrasada; seleção pegando falanges; estado de animação obsoleto após
  reprocessar.
- **Build de lançamento (R8)** instalada no emulador, importação por content URI da MediaStore e
  análise completa com MediaPipe — ver §8.

## 8. Build de lançamento

`dist/KineTrace-Mocap-1.0.6.apk` (versionCode 7) — 72 MB (+3,7 MB do Face Landmarker), mesma chave
(certificado SHA-256 `35f60e19…51db35`, instala por cima da 1.0.5).
SHA-256 do APK `47a25839607b54bc8bf67e452e6e609358957189a46562661a2c8b151f8831ec`.

Versão anterior: `KineTrace-Mocap-1.0.5.apk` (versionCode 6) — 68 MB, assinada com a chave do projeto (`apksigner verify` OK),
minSdk 28 (Android 9), targetSdk 35, ABIs arm64-v8a + armeabi-v7a, **sem permissão de Internet**.
SHA-256 `1a31c7acb09477b51aa2bceb9d46d9adf0cf5fa0959b8937c00338c770108927` (mesma chave de assinatura das versões anteriores, instala por cima).

Teste da build minificada (variante idêntica com a biblioteca x86_64 adicionada para o emulador):
1. primeira execução **travou** ao criar o Pose Landmarker: `NoClassDefFoundError
   com.google.mediapipe.framework.Graph … no caller found on the stack` — o R8 ofuscou o Flogger, que o
   MediaPipe usa e que localiza o chamador pelo nome da classe;
2. corrigido com regras `-keep` para `com.google.common.flogger` (`app/proguard-rules.pro`); também passou
   a marcar como "Análise interrompida" um projeto que ficou "Em análise" após o processo morrer;
3. reexecução: importação → análise (pose + mãos, fallback GPU→CPU) → reconstrução → área de animação
   **concluída sem erros**. O caso-limite de um clipe de 2 quadros mostrou o esqueleto acima do chão;
   corrigido (estimativa do chão para clipes curtos) e coberto por teste.

Lint (`./gradlew :app:lintDebug`): **0 erros**, 14 avisos de estilo (ex.: sugestões de extensões KTX).

## 9. Desempenho e memória

- 10 min de vídeo (18 000 quadros @30 fps): leitura da captura 0,19 s, reconstrução 3,0 s, BVH 1,5 s
  (21 MB) no JVM; pico de heap ≈ 210 MB (o app usa `largeHeap` e limita o número de quadros pela classe
  do aparelho: 54 000 / 27 000 / 12 000).
- A decodificação mantém um único quadro em memória e a captura é gravada em streaming no disco.
- Velocidade de IA no emulador sem aceleração: ~30 s/quadro (pose lite) — não representativa. Num
  Galaxy S24 FE (Exynos 2400e, GPU Xclipse 940) espera-se dezenas de quadros/s com GPU; **não foi
  possível medir em aparelho físico neste ambiente**.

## 10. Não testado / limitações conhecidas

- Nenhum aparelho físico estava disponível: desempenho real, GPU delegate real e gravação pela câmera
  (intent `VIDEO_CAPTURE` — o emulador não tem app de câmera) não foram exercitados.
- FBX não testado no SDK da Autodesk (Unity/Unreal).
- A precisão absoluta em vídeos reais depende do FOV assumido e da distorção da lente (ex.: o vídeo
  grande-angular `people-detection` produz leve inclinação do corpo).
