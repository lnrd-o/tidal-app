# BeatNet: CRNN and Particle Filtering for Online Joint Beat Downbeat and Meter Tracking

Mojtaba Heydari, Frank Cwitkowitz, Zhiyao Duan. ISMIR 2021. [Original](https://arxiv.org/abs/2108.03576)

## En corto

Sigue el beat, el 1 y el compás mientras suena la música, sin ver el futuro. Una red pequeña da las curvas y un filtro de partículas en dos etapas lleva la cuenta: primero el pulso, después el compás.

## Números

- GTZAN en vivo: downbeat F1 46,5, muy por debajo de lo que se consigue con la canción entera.

## Qué hizo D'JAI con esto

Idea: las dos etapas (pulso y luego compás) de `BarTracker`. Y una decisión: como en vivo se acierta mucho menos, D'JAI lee la canción entera antes de mezclarla.
