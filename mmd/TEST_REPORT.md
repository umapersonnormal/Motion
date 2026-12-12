# KineStage — relatório de testes

Data: 12/12/2026 · APK: `dist/KineStage-1.0.0.apk` (assinado, R8; arm64-v8a + armeabi-v7a)

## 1. Testes automáticos (`:mmd-core`, JVM)

Rodados com `MMD_TEST_ASSETS` apontando para os arquivos de teste de terceiros (não versionados).
Resultado: **16 testes, 0 falhas**.

| Suíte | O que verifica | Resultado |
|---|---|---|
| ParserTest (6) | PMX da Teto (as duas versões), PMD da Miku, VMD de dança, VMD de câmera e VPD comparados com o MMD Tools: contagens, morphs por tipo, corpos rígidos e juntas, valores de amostra | ok |
| OracleTest (3) | Posição dos ossos comparada com Blender + MMD Tools sobre `wavefile_v2.vmd`, com Miku (PMD) e Teto (PMX com 付与) | ok; detalhes abaixo |
| CameraTest (1) | Câmera do VMD comparada com a câmera MMD do MMD Tools | erro 0,0000 em posição, direção, up e FOV |
| PhysicsTest (2) | Teto (130 corpos, 198 juntas) e Miku (45 corpos, 27 juntas) em repouso e em 40 s de dança | ok; detalhes abaixo |
| AssetsTest (4) | RAR4 da Teto, ZIP com nomes Shift-JIS, proteção contra "zip-slip", resolução de caminhos sem diferenciar maiúsculas, TGA e DDS (DXT1) | ok |

Detalhes do OracleTest (ossos):
- Fora das cadeias de IK: erro de 0,00004 unidade nos quadros que caem em chaves e até 0,05 entre
  chaves (o Blender interpola cada componente do quatérnio separadamente; o MMD usa slerp).
- Tornozelos (efetores do IK): até 0,17 unidade de distância do oráculo. Esse teste aceita até 0,2.

Detalhes do PhysicsTest:
- Nenhum NaN e nada atravessa o chão.
- Separação das juntas: mediana de 0,002 e percentil 99 de 0,22 unidade.
- A física de fato move os ossos de cabelo e saia (até 2,9 unidades em relação à pose sem física).

Os testes de `:mocap-core` (KineTrace) continuam passando: 59 testes, 0 falhas.

## 2. Testes no emulador (Android 11, x86_64, renderização por software SwiftShader)

| Fluxo | Resultado |
|---|---|
| Importar `Kasane_Teto_SynthV.rar` | 2 modelos encontrados, nomes japoneses lidos do cabeçalho |
| Importar `.pmd`, `.vmd` (dança e câmera) e `.vpd` | Listados nas abas certas (Modelos, Movimentos, Câmera) |
| Colocar a Teto no palco | Modelo renderizado com texturas, toon, mapas de esfera, contorno e chão |
| Aplicar a dança | 140 ossos e 30 expressões ligados; a linha do tempo mostra 0–2809 |
| Aplicar a câmera do VMD e reproduzir | Câmera, poses e expressões (olhos fechados, sorriso) acompanham a música |
| Arrastar a tela | Troca para a câmera livre |
| Física → "Mostrar corpos rígidos" | Corpos desenhados sobre a malha (verde, vermelho, amarelo) |
| Info | Contagens, os 61 ossos da dança que não existem na Teto e os termos do autor |
| APK de lançamento (R8) | Bullet carrega via JNI sem erros; dança e física funcionando |

O emulador renderiza por software a 1–2 qps. Num celular com GPU a taxa é bem maior. O app limita a
60 qps.

### Problemas encontrados e corrigidos nos testes

1. **Contorno cobrindo o modelo.** Depois do espelhamento em Z, as faces frontais do MMD ficam no
   sentido horário. A passada de contorno desenhava as faces frontais sobre o modelo.
   Correção: `glFrontFace(GL_CW)`.
2. **Carregamento travado em "Carregando…".** A thread de renderização reocupava o lock do palco a
   cada quadro e deixava a thread de carregamento sem vez.
   Correção: lock justo (`ReentrantLock(true)`).

### Limitações conhecidas

- O seletor de arquivos do sistema (DocumentsUI) desta imagem de emulador não respondia a toques
  automatizados e chegou a travar sozinho (`StaleDataException` dentro do DocumentsUI). Por isso a
  importação no emulador foi testada mandando os arquivos ao app com um intent VIEW. Esse caminho
  usa o mesmo código de importação (`Library.importFile`) que o seletor usa.
- RAR versão 5 não é suportado (o junrar só lê RAR4). O app pede para recompactar em ZIP ou importar
  a pasta.
- A exportação de vídeo (MP4) não foi implementada.
- Nas cadeias longas de IK (por exemplo, cabelo com IK), o KineStage segue o comportamento do MMD,
  que limita o ângulo por iteração. O resultado pode ficar diferente do IK do Blender.
