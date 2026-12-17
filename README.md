# KineTrace Mocap — captura de movimento 3D por vídeo, no Android

KineTrace transforma um vídeo comum (galeria, arquivo ou câmera do celular) em uma **animação de
esqueleto 3D** com 52 ossos — corpo, coluna, cabeça, mãos com todas as falanges, pernas e pés — e exporta
para **BVH, FBX, GLB/glTF, CSV, JSON e VMD**, prontos para Blender, Unity, Unreal Engine, Godot e
MikuMikuDance.

Tudo roda **no aparelho** (MediaPipe/TensorFlow Lite com GPU quando disponível, CPU/XNNPACK como
alternativa). O app não tem permissão de Internet.

> **Transparência:** uma câmera RGB não mede profundidade. A coordenada Z de cada articulação é uma
> estimativa da IA; a distância até a câmera, o chão e a inclinação da câmera são estimados
> geometricamente. Articulações com baixa visibilidade e dedos sem rastreamento são marcados como
> **inferidos** (vermelho no app, campo `confidence` nos arquivos). Veja "Limitações".

---

## Funcionalidades

| Área | O que está implementado |
|---|---|
| Importação | Galeria (Photo Picker), Arquivos (SAF: MP4, MOV, MKV, WebM, 3GP), gravação pela câmera, "Compartilhar/Abrir com" de outros apps; verificação de decodificador; permissão persistente ou cópia local |
| Pré-análise | Pré-visualização (ExoPlayer), seleção de trecho, taxa de quadros (12–60 fps ou original), qualidade (Lite/Full/Heavy/automática), mãos on/off, rosto on/off, FOV da câmera, suavização, foot locking, root motion |
| Visão computacional | MediaPipe Pose Landmarker (BlazePose GHUM 3D, 33 pontos 2D + 3D métricos) em modo VIDEO; Hand Landmarker (21 pontos/mão) em **recortes ampliados ao redor de cada pulso** guiados pela pose; Face Landmarker (52 expressões: piscadas, olhar, boca, sobrancelhas) num recorte ampliado da cabeça |
| Reconstrução 3D | Profundidade da raiz por ajuste de perspectiva; troca esquerda/direita; outliers (Hampel); pontes de lacunas; One-Euro bidirecional; estimativa do chão (RANSAC) e da inclinação da câmera; comprimentos de osso constantes; rotações por articulação (eixo + torção) com limites anatômicos; mãos/dedos 3D; reparo de picos; contato com o chão; **ancoragem dos pés** (pé apoiado fica fixo no ponto onde pousou, sola no chão, sem flutuar nem afundar; parado = raiz sem deriva lateral; saltos curtos preservados) + IK de duas articulações; **expressão facial** (lacunas curtas interpoladas, longas relaxam para neutro); análise de locomoção (parado/andando/correndo/saltando/agachado) |
| Visualizador 3D | OpenGL ES 3.0: esqueleto (ossos e articulações) ou **modelo humano** (manequim com skinning na GPU), chão, trajetória, contato dos pés, câmera estimada; orbitar/zoom/pan por toque; vistas Frente/Lados/Costas/Topo/Câmera original; seleção de articulação por toque |
| Reprodução | Play/pause, quadro a quadro, início/fim, velocidade 0,1×–2×, loop, interpolação entre quadros |
| Comparação | Vídeo original sincronizado com os landmarks 2D sobrepostos, lado a lado com a reconstrução |
| Timeline | Régua, faixa de locomoção, mapa de confiança por quadro (ou da articulação selecionada), contatos E/D, poses-chave automáticas, keyframes de edição, trecho selecionado |
| Edição | Rotação por articulação com propagação suave, mover mão/pé por **IK**, mover quadril, suavizar, remover tremores, corrigir anomalias, interpolar trecho, reverter para a IA, editar contatos, retravar pés, desfazer/refazer, salvamento automático |
| Exportação | BVH (cm ou m), FBX 7.4 binário, GLB (esqueleto + skin + manequim + animação), CSV (posições por articulação), JSON (tudo, incl. confiança e metadados), **VMD** para MikuMikuDance e modelos MMD (nomes de ossos padrão, 30 qps, IK das pernas desligado, morphs faciais まばたき/ウィンク/あいうえお/sobrancelhas e olhar em 両目); JSON/CSV incluem os 52 pesos faciais; clipe inteiro ou trecho; compartilhar ou "Salvar em…" |
| Desempenho | Detecção de RAM/núcleos/SoC → modelo e resolução automáticos; GPU com fallback CPU; decodificação em streaming (1 quadro em memória); captura gravada em disco durante a análise; serviço em primeiro plano + wake lock para vídeos longos |

---

## Arquitetura

```
core/  (:mocap-core — Kotlin puro/JVM, 100% testável fora do Android)
app/   (:app — Android: vídeo, MediaPipe, OpenGL ES, Jetpack Compose)
tools/ (validação no desktop: mesmo pipeline de visão em Python, validadores glTF/Blender)
```

Mapeamento dos 13 módulos pedidos:

| Módulo | Onde |
|---|---|
| 1. VideoImporter | `app/.../video/VideoImporter.kt` |
| 2. VideoDecoder | `app/.../video/VideoDecoder.kt` + `core/.../video/YuvConverter.kt`, `FrameSampler` |
| 3. PoseDetection | `app/.../vision/PoseDetector.kt` |
| 4. HandTracking | `app/.../vision/HandTracker.kt` + `core/.../capture/HandRoi.kt` |
| 5. DepthEstimation | `core/.../depth/` (`RootDepthSolver`, `FloorEstimator`, `CameraModel`) |
| 6. Pose3DReconstruction | `core/.../reconstruction/` (`Pose3DReconstructor`, `LandmarkTracks`, `BodyProportions`, `JointSolver`) |
| 7. SkeletonSystem | `core/.../skeleton/` (`HumanSkeleton` 52 juntas, `Skeleton` FK) + `motion/MotionClip` |
| 8. MotionFiltering | `core/.../filtering/` (One-Euro, Hampel, lacunas, filtros de quaternion, reparo de picos) |
| 9. InverseKinematics | `core/.../ik/` (`TwoBoneIK`, `FootContactDetector`, `FootLocker`) |
| 10. AnimationTimeline | `core/.../timeline/` + `app/.../ui/Timeline.kt` |
| 11. MotionEditor | `core/.../editor/MotionEditor.kt` + `app/.../ui/AnimationScreen.kt` (aba Editar) |
| 12. ExportEngine | `core/.../export/` (BVH, FBX, GLB, CSV, JSON, VMD, `MannequinMesh`) |
| 13. Renderer3D | `app/.../render/` (`SkeletonRenderer`, shaders GLES 3.0, `OrbitCamera`) |

### Pipeline

```
vídeo ─► MediaCodec (YUV→RGB, rotação, escala, amostragem de fps)
      ─► Pose Landmarker (VIDEO) ─► recortes dos pulsos ─► Hand Landmarker ×2
                                  └► recorte da cabeça ─► Face Landmarker (blendshapes)
      ─► captura .ktcap (gravada em streaming)
      ─► LandmarkTracks: profundidade da raiz (perspectiva) · troca E/D · Hampel · lacunas · One-Euro
      ─► FloorEstimator: chão por RANSAC nos contatos (ou postura) → alinhamento à gravidade
      ─► BodyProportions: comprimentos medianos simétricos → esqueleto em T-pose
      ─► JointSolver: rotação de cada junta (mira + eixo secundário, torção limitada, cotovelo/joelho sem hiperextensão)
      ─► filtros de quaternion · reparo de picos · limite de velocidade de juntas inferidas
      ─► contatos · foot locking (raiz + IK) · locomoção
      ─► MotionClip (.ktclip) ─► visualizador / editor / exportadores
```

### Avaliação dos motores de IA (item 2 do pedido)

| Candidato | Resultado da avaliação | Decisão |
|---|---|---|
| **MediaPipe Pose Landmarker** (BlazePose GHUM 3D) | 33 pontos incl. calcanhar/ponta do pé, **3D métrico**, rastreamento temporal, TFLite com GPU, 3 tamanhos, Apache-2.0 | **Usado** (Lite/Full/Heavy conforme o aparelho) |
| **MediaPipe Hand Landmarker** | 21 pontos/mão (todas as falanges), 3D métrico, Apache-2.0 | **Usado**, em recortes ampliados por pulso |
| **MediaPipe Face Landmarker** | 478 pontos + 52 blendshapes estilo ARKit + matriz da cabeça, Apache-2.0 | **Usado**, num recorte ampliado da cabeça |
| MediaPipe Holistic | API legada (não existe na MediaPipe Tasks atual); usa os mesmos modelos de pose/mão | Substituído pela combinação Pose + Hand com recortes |
| MoveNet | Somente 17 pontos 2D, sem mãos nem pés | Rejeitado (não atende mãos/pés/3D) |
| RTMPose / ViTPose | 2D apenas; ViTPose pesado demais para celular; exigiria um "lifter" 2D→3D adicional | Não usado |
| Lifters temporais 3D (VideoPose3D, MotionBERT etc.) | Bons resultados acadêmicos, mas licenças não-comerciais (CC BY-NC) em pesos públicos | Não distribuíveis no APK; a coerência temporal é feita pelos filtros/restrições próprios |

---

## Instalação rápida

O APK pronto está em [`dist/KineTrace-Mocap-1.0.6.apk`](dist/KineTrace-Mocap-1.0.6.apk) (Android 9+,
ARM 64/32 bits, 68 MB). Copie para o celular e abra (permita "instalar apps desconhecidos" para o
gerenciador de arquivos). Ele foi assinado com uma chave gerada para este build; para publicar na Play
Store, gere a sua própria chave (veja `keystore/README.md`) e recompile.

## Compilação

Requisitos: JDK 17+ (testado com 21), Android SDK (platform 36, build-tools 35), Internet no
primeiro build (dependências Maven e download dos modelos).

```bash
# testes do motor (JVM, ~30 s)
./gradlew :mocap-core:test

# APK de depuração
./gradlew :app:assembleDebug

# APK de lançamento (assinado com keystore/keystore.properties, se existir; senão com a chave de debug)
./gradlew :app:assembleRelease
# -> app/build/outputs/apk/release/app-release.apk

# testes instrumentados (aparelho ou emulador conectado)
./gradlew :app:connectedDebugAndroidTest
```

Os modelos `.task` são baixados de `storage.googleapis.com/mediapipe-models` pela tarefa
`downloadModels` e conferidos por SHA-256 (ver `app/build.gradle.kts`).

Assinatura própria: crie `keystore/keystore.properties`:
```
storeFile=keystore/release.jks
storePassword=...
keyAlias=...
keyPassword=...
```

Validação externa dos arquivos exportados (opcional):
```bash
./gradlew :mocap-core:test            # gera core/build/export-samples/*
npm install gltf-validator && node tools/validation/validate_gltf.mjs core/build/export-samples/*.glb
pip install bpy && python tools/validation/validate_blender.py core/build/export-samples warrior
tools/validation/validate_assimp.sh core/build/export-samples/*.fbx   # requer o comando assimp
```

---

## Usando as animações exportadas

Convenção: metros (BVH em cm por padrão), **Y para cima**, personagem de frente para **+Z**, pose de
repouso em **T**. Nomes de ossos no padrão `Hips/Spine/LeftUpLeg/LeftHandIndex1…`.

- **Blender**: *File → Import → Motion Capture (.bvh)* (escala 0.01 para cm), *glTF 2.0 (.glb)* ou *FBX*.
  Validado com Blender 5.3: 52 ossos, intervalo de quadros correto, posições idênticas às de referência.
- **Unity**: importe o FBX ou GLB; *Rig → Humanoid* (os nomes são reconhecidos automaticamente) e
  retarget para qualquer personagem humanoide.
- **Unreal Engine**: importe o FBX como animação de esqueleto; use o IK Retargeter para o seu personagem.
- **Godot 4**: importe o GLB (cena com Skeleton3D, malha e AnimationPlayer).

---

## Limitações (honestas)

- **Profundidade é inferida**, não medida. Movimentos na direção da câmera são os menos precisos.
- O FOV da câmera é assumido (padrão 69°, câmera principal de celular); altere para ultra-wide/tele.
- Vídeos com várias pessoas: o modelo segue uma pessoa por vez; trocas de pessoa geram saltos.
- Dedos dependem da resolução das mãos no vídeo; mãos pequenas/borradas/ocultas recebem pose neutra
  mantida e são marcadas como inferidas.
- Oclusões longas são preenchidas pela estimativa do próprio modelo e sinalizadas.
- O FBX (com manequim com pele, no padrão Mixamo) foi validado no Blender e no Assimp; o SDK da Autodesk (Unity/Unreal) e o Prisma 3D não puderam ser testados aqui. Se algum
  programa rejeitar o FBX, use GLB ou BVH, que são formatos abertos e validados.
- Emulador x86 sem GPU: a análise funciona, mas é muito lenta (CPU emulada); em aparelhos reais com
  GPU (ex.: Galaxy S24 FE) o modelo Heavy roda em tempo próximo ao real.

Licenças e créditos completos: [`LICENSES.txt`](LICENSES.txt) (também dentro do app: Configurações →
Licenças e créditos). Relatório de testes: [`docs/TEST_REPORT.md`](docs/TEST_REPORT.md).
