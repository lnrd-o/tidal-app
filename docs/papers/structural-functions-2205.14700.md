# To Catch a Chorus, Verse, Intro, or Anything Else: Analyzing a Song with Structural Functions

Ju-Chiang Wang, Yun-Ning Hung, Jordan B. L. Smith. ICASSP 2022. [Original](https://arxiv.org/abs/2205.14700)

## En corto

Da nombre a cada parte de la canción con siete clases (intro, estrofa, estribillo, puente, outro, instrumental y silencio), calculando a lo largo del tiempo cuánto se parece a cada una.

## Números

- Trabaja por ventanas de 24 s; con más contexto acierta mejor el nombre y peor el límite.

## Qué hizo D'JAI con esto

Idea: los nombres de las partes que se ven en el reproductor. No hay código ni pesos en su página, así que las partes salen de `SectionDetector` y de la letra.
