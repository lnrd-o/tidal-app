# Stem separation models

MyTidal does not carry these models inside the app. The app downloads them, on the listener's request, from the `models-1` release of this repository, and checks the size and the SHA-256 of every file (the list is `app/src/main/assets/stems_models.json`).

| Model | Origin | Code licence |
| --- | --- | --- |
| Spleeter (4 stems) | Deezer, https://github.com/deezer/spleeter | MIT |
| Open-Unmix (umxhq) | Stöter, Uhlich, Liutkus and Mitsufuji, https://github.com/sigsep/open-unmix-pytorch | MIT |
| SCNet (4 stems) | https://github.com/starrytong/SCNet | MIT |

The files were converted to ONNX by the scripts in `tools/model`. The weights of Open-Unmix and SCNet were trained on MUSDB18-HQ, a data set that is licensed for non-commercial research: use the models for listening and study, not for a commercial product. The licence of each project is the one to read for its own terms.
