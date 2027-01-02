# Explore This! Beat and Downbeat Tracking From a Learned Tatum Grid

Robert Kihlborg, André Holzapfel, Jan Schlüter. ISMIR 2026. [Original](https://arxiv.org/abs/2610.14817)

## En corto

Primero predice una rejilla de pulsos mínimos y luego agrupa esos pulsos en beats y compases, con varias opciones de tempo y compás a la vez. Explica bien el problema de fondo: una probabilidad por instante no puede decir «o es este, o es aquel».

## Números

- Mejora la continuidad frente a los sistemas sin DBN, pero de media sigue por detrás de los mejores con DBN.

## Qué hizo D'JAI con esto

Idea: la seguridad del 1 se calcula sobre todos los recorridos posibles de la canción y no con la altura de un pico. Un ritmo ambiguo sale con seguridad baja.
