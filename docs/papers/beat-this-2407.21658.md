# Beat This! Accurate Beat Tracking Without DBN Postprocessing

Francesco Foscarin, Jan Schlüter, Gerhard Widmer. ISMIR 2024. [Original](https://arxiv.org/abs/2407.21658)

## En corto

Un transformer que da, para cada 20 ms, la posibilidad de un beat y de un 1. No usa el filtro DBN de costumbre, que supone un compás y un tempo fijos. A cambio, pierde continuidad: acierta más golpes sueltos pero se salta la cuenta más a menudo.

## Números

- GTZAN, downbeat F1: 78,3 el modelo grande, 77,2 el pequeño, 77,4 el grande con DBN.
- GTZAN, continuidad del 1 (CMLt): 67,3 el grande, 65,3 el pequeño, **73,3 con DBN**.

## Qué hizo D'JAI con esto

**La app lo incluye** (versión small0, licencia MIT). D'JAI toma sus dos curvas enteras y no solo los picos. El modelo grande pesa unas nueve veces más y gana un punto: no compensa. Lo que faltaba era la continuidad, y por eso existe `BarTracker`.
