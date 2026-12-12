# KineStage — palco MMD para Android

Aplicativo Android que abre modelos e animações no formato do MikuMikuDance e mostra a
animação, a física e a iluminação em tempo real, no próprio celular e sem internet.

| Recurso | O que o KineStage faz |
|---|---|
| Modelos | `.pmx` (2.0 e 2.1) e `.pmd`, com texturas PNG/JPG/BMP/TGA/DDS, mapas de esfera `.sph`/`.spa` e toon próprios do modelo |
| Movimentos | `.vmd`: ossos com interpolação Bézier, expressões, chaves de IK liga/desliga, câmera e luz |
| Poses | `.vpd` |
| Importação | arquivo único, pasta do modelo (com texturas) ou pacote `.zip` (nomes japoneses Shift-JIS) / `.rar` (RAR4) |
| Esqueleto | herança de rotação/translação (付与), IK CCD com limites por eixo (joelhos), camadas de deformação e "deformar após a física" |
| Expressões | vértice, UV, osso, material e grupo; controles deslizantes por categoria |
| Física | Bullet: corpos rígidos (seguir osso, física, física + osso), juntas 6DOF com molas, grupos de colisão, chão, gravidade ajustável, exibição dos corpos rígidos |
| Iluminação | sombreamento do MMD (difusa + ambiente, textura, esfera, toon, especular), direção e cor da luz, luz do VMD, contorno, sombra no chão, auto-sombra (shadow map) |
| Câmera | câmera do VMD ou câmera livre (girar, mover, zoom) |
| Reprodução | play/pausa, quadro a quadro, linha do tempo, repetição, velocidade 0,25× a 2×, música sincronizada |

## Como usar

1. **Importar** → *Arquivos* (PMX, PMD, VMD, VPD, ZIP, RAR, áudio) ou *Pasta do modelo*.
   Para que as texturas venham junto, importe a pasta inteira do modelo ou o ZIP/RAR original.
2. Toque no modelo: ele vai para o **Palco**.
3. Na biblioteca (ou no painel *Movimento* do palco), toque em um `.vmd`/`.vpd` para aplicar ao
   modelo selecionado; um VMD só de câmera vira a câmera; uma música toca junto com a dança.
4. Painéis do palco: *Modelos*, *Movimento*, *Física*, *Luz e sombra*, *Expressões*, *Câmera* e
   *Info* (contagens, texturas ausentes e o comentário/termos de uso do autor do modelo).

Gestos: um dedo gira a câmera, dois dedos movem e aproximam, e um toque duplo centraliza.

## Arquitetura

```
mmd/core  (:mmd-core, Kotlin/JVM, testável sem Android)
  format/   PmxParser, PmdParser (convertido para a semântica PMX), VmdParser, VpdParser
  anim/     MmdRuntime (ossos, 付与, IK, morphs), MotionBinding (VMD → modelo), câmera/luz
  physics/  MmdPhysics (Bullet via gdx-bullet)
  assets/   ArchiveImport (ZIP/RAR seguros), PathResolver (caminhos estilo Windows), TGA/DDS
mmd/app   (:mmd-app, Android, Jetpack Compose + OpenGL ES 3.0)
  render/   GlView, StageRenderer, ModelGpu, Shaders (skinning BDEF/SDEF na GPU)
  engine/   Stage (relógio de 30 qps, física), StageAudio
  data/     Library (biblioteca privada do app)
  ui/       biblioteca, palco e painéis
```

O modelo é animado no espaço de coordenadas do próprio MMD (mão esquerda). Só na hora de desenhar
o eixo Z é espelhado. O skinning usa uma textura de ponto flutuante com as matrizes dos ossos, então
não há limite de ossos.

## Validação

Os testes de `:mmd-core` comparam o KineStage com o Blender + MMD Tools, usado como oráculo,
sobre os mesmos arquivos:

- **Leitores:** as contagens e os valores de amostra batem com o MMD Tools (vértices, faces,
  materiais, ossos, morphs por tipo, corpos rígidos, juntas, chaves de VMD e de câmera, poses VPD).
- **Ossos:** comparação ao longo da dança `wavefile_v2.vmd`, com a Miku (PMD) e a Teto (PMX com
  ossos de herança).
  - Nos quadros que caem exatamente em chaves, o erro é de 0,00004 unidade.
  - Entre chaves, o erro é de até 0,05 unidade, porque o Blender interpola cada componente do
    quatérnio separadamente e o MMD usa slerp.
  - As cadeias de IK foram verificadas à parte: o MMD limita o ângulo de cada iteração e o IK do
    Blender não tem esse limite.
- **Câmera VMD:** posição, direção, vetor "up" e campo de visão idênticos aos do MMD Tools em
  todos os quadros testados.
- **Física:** a Teto (130 corpos, 198 juntas) e a Miku (45 corpos, 27 juntas) se acomodam em
  repouso e passam por 40 s de dança.
  - Não aparece nenhum NaN e nada atravessa o chão.
  - As juntas se separam pouco: percentil 99 de 0,22 unidade.
  - A física de fato move o cabelo e a saia.
- **Importação:** o RAR da Teto é extraído e todas as 26 texturas são encontradas; ZIP com nomes
  Shift-JIS funciona; caminhos que tentam sair da pasta ("zip-slip") são bloqueados.

Os arquivos de teste de terceiros não são versionados. Defina `MMD_TEST_ASSETS` para rodar esses
testes; sem a variável, eles são ignorados:

```
MMD_TEST_ASSETS=/caminho/mmdtest ./gradlew :mmd-core:test
./gradlew :mmd-app:assembleRelease
```

O resultado dos testes no emulador está em `mmd/TEST_REPORT.md`.

## Licenças

Veja `mmd/LICENSES.txt` (também na tela *Licenças* do app). O MMD Tools (GPL-3.0) foi usado só como
referência e oráculo de testes. Nenhum código dele, nem do MikuMikuDance, está no app.
