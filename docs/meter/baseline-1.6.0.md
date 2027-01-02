# D'JAI meter: 1.6.0

- Synthetic songs only. Accuracy with real songs: unverified.

| Metric | baseline_1_6_0 |
|---|---|
| beat_f1 | 0.966 |
| beat_f1_35ms | 0.957 |
| downbeat_f1 | 0.760 |
| downbeat_f1_100ms | 0.760 |
| cmlt | 0.722 |
| amlt | 0.731 |
| half_bar | 0.029 |
| song_flip_rate | 0.157 |
| flip_plus_1 | 0.078 |
| flip_plus_2 | 0.000 |
| flip_plus_3 | 0.059 |
| meter_wrong | 0.000 |
| mix_window_flip_rate | 0.206 |
| mid_track_jumps_per_100 | 256.863 |
| phrase_mae_8 | 1.305 |
| phrase_mae_16 | 1.612 |
| phrase_mae_32 | 3.245 |
| phase_median_ms | 14.325 |
| phase_p95_ms | 19.519 |
| brier | 0.140 |
| ece | 0.073 |

## By case: downbeat F1 / CMLt / song flips / jumps

| Case | baseline_1_6_0 |
|---|---|
| pickup | 0.868 / 0.829 / 0 of 6 / 13 |
| kick_1_3 | 0.955 / 0.935 / 0 of 3 / 1 |
| four_on_floor | 0.955 / 0.935 / 0 of 3 / 1 |
| cut_start | 0.037 / 0.028 / 6 of 6 / 21 |
| halftime | 0.541 / 0.400 / 1 of 3 / 22 |
| dembow | 0.967 / 0.936 / 0 of 3 / 1 |
| 3_4 | 0.972 / 0.951 / 0 of 3 / 3 |
| ambient_intro | 0.889 / 0.824 / 0 of 3 / 6 |
| break | 0.917 / 0.866 / 0 of 6 / 20 |
| silence | 0.955 / 0.935 / 0 of 3 / 1 |
| drift | 0.707 / 0.666 / 1 of 6 / 36 |
| vocal_intro | 0.988 / 0.976 / 0 of 3 / 0 |
| edit | 0.639 / 0.604 / 0 of 3 / 6 |
| ambiguous | confidence 0.880 |

## Worst five: baseline_1_6_0

- cut_start1-96: offset 3, confidence 0.841, first error at 0.5 s, CMLt 0.000
- cut_start3-118: offset 1, confidence 0.900, first error at 0.5 s, CMLt 0.000
- cut_start1-118: offset 3, confidence 0.637, first error at 0.5 s, CMLt 0.000
- cut_start3-132: offset 1, confidence 0.885, first error at 0.6 s, CMLt 0.000
- cut_start1-132: offset 3, confidence 0.843, first error at 0.6 s, CMLt 0.024
