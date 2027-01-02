# BEAST: Online Joint Beat and Downbeat Tracking Based on Streaming Transformer

Chih-Cheng Chang, Li Su. ICASSP 2024. [Original](https://arxiv.org/abs/2312.17156)

## En corto

Un transformer que trabaja por bloques, para seguir el ritmo en vivo con menos de 50 ms de retraso.

## Números

- F1 de 80,0 en beats y de 46,8 en el 1, con la red a menos de 50 ms.

## Qué hizo D'JAI con esto

No se usa. Confirma, junto con BeatNet, que el 1 en vivo no es fiable: la escucha en directo solo cuenta mientras no haya un análisis completo, y no cambia el 1 por un solo compás (`BarKeeper`).
