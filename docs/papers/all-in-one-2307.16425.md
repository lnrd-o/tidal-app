# All-In-One Metrical and Functional Structure Analysis with Neighborhood Attentions on Demixed Audio

Taejun Kim, Juhan Nam. WASPAA 2023. [Original](https://arxiv.org/abs/2307.16425)

## En corto

Un solo modelo pequeño (unos 300 000 parámetros) da beats, el 1, los límites de las partes y su nombre. Aprender las tres primeras cosas juntas ayuda a todas.

## Números

- Harmonix: downbeat F1 0,915 y límites de partes HR.5F 0,660.
- Sin separar instrumentos baja a 0,901 y 0,614 aproximadamente (estudio de ablación).

## Qué hizo D'JAI con esto

Idea: las partes de la canción y los compases se apoyan entre sí. Por eso el inicio de una sección cuenta como pista del 1, y las partes se alinean a frases que empiezan en un 1. No se incluye: necesita separar los instrumentos de cada canción.
