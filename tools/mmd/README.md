# Ferramentas MMD (desenvolvimento)

Scripts que rodam no Blender, como módulo `bpy`, junto com o add-on **MMD Tools** (GPL-3.0). São
usados só no desenvolvimento e na validação; nada deles vai para o APK.

| Script | Uso |
|---|---|
| `bvh_to_vmd.py` | Converte um BVH do KineTrace em VMD para um modelo PMX (ver detalhes abaixo) |
| `validate_vmd.py` | Recarrega o VMD com o MMD Tools num modelo novo e compara com o BVH (direção dos segmentos, trajeto do quadril) e com a pose de referência |
| `render_vmd.py` | Renderiza quadros do modelo com o VMD ao lado do esqueleto do BVH |
| `oracle_dump_pose.py`, `oracle_dump_camera.py` | Geram os oráculos usados pelos testes do `:mmd-core` (posição dos ossos e câmera do VMD) |

O que o `bvh_to_vmd.py` faz:
- Usa os nomes japoneses dos ossos do próprio modelo.
- Recentraliza o primeiro quadro na origem, só no plano horizontal.
- Posiciona 足ＩＫ e つま先ＩＫ sobre os pés.
- Desliga o IK das pernas no quadro 0, para o MMD reproduzir a perna capturada exatamente.
- Reamostra qualquer taxa de quadros do BVH (30 ou 60 qps, por exemplo) para os 30 qps do VMD,
  mantendo a duração. A validação compara os quadros pelo tempo.

Exemplo:

```
python -I bvh_to_vmd.py <pasta-com-mmd_tools> modelo.pmx captura.bvh saida.vmd
python -I validate_vmd.py <pasta-com-mmd_tools> modelo.pmx saida.vmd captura.bvh <k> saida.vmd.ref.tsv
```

`<k>` é a escala de altura que o `bvh_to_vmd.py` imprime. O teste `BvhVmdTest` do `:mmd-core`
reproduz o VMD no motor do KineStage e o compara com `saida.vmd.ref.tsv`.
