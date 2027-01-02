# Mosaikbox: Improving Fully Automatic DJ Mixing Through Rule-based Stem Modification and Precise Beat-Grid Estimation

Robert Sowula, Peter Knees. ISMIR 2024. [Original](https://repositum.tuwien.at/handle/20.500.12708/212628)

## En corto

Un DJ automático para música electrónica. Ajusta una rejilla fija de 4/4 a los beats de BeatNet, y quita la batería o la voz de una canción cuando chocan con las de la otra.

## Números

- Tempo con 1 % de tolerancia: 69,6 % frente a 67,0 % del mejor anterior; con 4 %, peor (82,3 frente a 87,3).
- Quitar stems con reglas mejora de forma significativa la transición (3,46 frente a 3,08). Añadir el ánimo de la letra, no.

## Qué hizo D'JAI con esto

Confirma dos piezas que ya estaban: la receta de stems y el coste de las voces que chocan. D'JAI no usa una rejilla fija para toda la canción: guarda cada beat y ajusta una rejilla corta donde se mezcla.
