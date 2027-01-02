# D'JAI meter: 1.7.0 against 1.6.0

- Synthetic songs only. Accuracy with real songs: unverified.

| Metric | baseline_1_6_0 | candidate_1_7_0 | candidate_noisy_curves |
|---|---|---|---|
| beat_f1 | 0.973 | 0.989 | 0.999 |
| beat_f1_35ms | 0.964 | 0.979 | 0.998 |
| downbeat_f1 | 0.769 | 0.988 | 1.000 |
| downbeat_f1_100ms | 0.769 | 0.989 | 1.000 |
| cmlt | 0.737 | 0.973 | 0.999 |
| amlt | 0.747 | 0.992 | 0.999 |
| half_bar | 0.030 | 0.000 | 0.000 |
| song_flip_rate | 0.157 | 0.000 | 0.000 |
| flip_plus_1 | 0.078 | 0.000 | 0.000 |
| flip_plus_2 | 0.000 | 0.000 | 0.000 |
| flip_plus_3 | 0.059 | 0.000 | 0.000 |
| meter_wrong | 0.000 | 0.000 | 0.000 |
| mix_window_flip_rate | 0.206 | 0.000 | 0.000 |
| mid_track_jumps_per_100 | 254.902 | 5.882 | 5.882 |
| phrase_mae_8 | 1.305 | 0.952 | 0.131 |
| phrase_mae_16 | 1.612 | 2.117 | 0.123 |
| phrase_mae_32 | 3.245 | 4.228 | 0.143 |
| phase_median_ms | 14.325 | 4.221 | 1.876 |
| phase_p95_ms | 19.519 | 19.876 | 6.059 |
| brier | 0.140 | 0.004 | 0.002 |
| ece | 0.073 | 0.004 | 0.020 |

## By case: downbeat F1 / CMLt / song flips / jumps

| Case | baseline_1_6_0 | candidate_1_7_0 | candidate_noisy_curves |
|---|---|---|---|
| pickup | 0.879 / 0.850 / 0 of 6 / 13 | 1.000 / 1.000 / 0 of 6 / 0 | 1.000 / 1.000 / 0 of 6 / 0 |
| kick_1_3 | 0.967 / 0.958 / 0 of 3 / 1 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| four_on_floor | 0.967 / 0.958 / 0 of 3 / 1 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| cut_start | 0.037 / 0.029 / 6 of 6 / 20 | 0.998 / 0.996 / 0 of 6 / 0 | 0.998 / 0.996 / 0 of 6 / 0 |
| halftime | 0.548 / 0.408 / 1 of 3 / 22 | 0.889 / 0.667 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| dembow | 0.979 / 0.959 / 0 of 3 / 1 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| 3_4 | 0.981 / 0.969 / 0 of 3 / 3 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| ambient_intro | 0.900 / 0.838 / 0 of 3 / 6 | 0.936 / 0.900 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| break | 0.928 / 0.884 / 0 of 6 / 20 | 1.000 / 1.000 / 0 of 6 / 0 | 1.000 / 1.000 / 0 of 6 / 0 |
| silence | 0.967 / 0.958 / 0 of 3 / 1 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| drift | 0.715 / 0.676 / 1 of 6 / 36 | 1.000 / 1.000 / 0 of 6 / 0 | 1.000 / 1.000 / 0 of 6 / 0 |
| vocal_intro | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 | 1.000 / 1.000 / 0 of 3 / 0 |
| edit | 0.647 / 0.610 / 0 of 3 / 6 | 0.984 / 0.976 / 0 of 3 / 3 | 0.996 / 0.984 / 0 of 3 / 3 |
| ambiguous | confidence 0.880 | confidence 0.178 | confidence 0.227 |

## Worst five: baseline_1_6_0

- cut_start1-96: offset 3, confidence 0.841, first error at 0.5 s, CMLt 0.000
- cut_start3-118: offset 1, confidence 0.900, first error at 0.5 s, CMLt 0.000
- cut_start1-118: offset 3, confidence 0.637, first error at 0.5 s, CMLt 0.000
- cut_start3-132: offset 1, confidence 0.885, first error at 0.6 s, CMLt 0.000
- cut_start1-132: offset 3, confidence 0.843, first error at 0.6 s, CMLt 0.024

## Worst five: candidate_1_7_0

- halftime-132: offset 0, confidence 0.642, first error at 1.0 s, CMLt 0.000
- ambient_intro-118: offset 0, confidence 0.980, first error at 2.0 s, CMLt 0.850
- ambient_intro-132: offset 0, confidence 0.995, first error at 1.1 s, CMLt 0.850
- edit-118: offset 0, confidence 0.952, first error at 44.2 s, CMLt 0.927
- cut_start3-132: offset 0, confidence 1.000, first error at -, CMLt 0.976

## Worst five: candidate_noisy_curves

- edit-118: offset 0, confidence 0.918, first error at -, CMLt 0.951
- cut_start3-132: offset 0, confidence 0.983, first error at -, CMLt 0.976
- pickup1-96: offset 0, confidence 0.986, first error at -, CMLt 1.000
- pickup2-96: offset 0, confidence 0.985, first error at -, CMLt 1.000
- kick_1_3-96: offset 0, confidence 0.925, first error at -, CMLt 1.000
