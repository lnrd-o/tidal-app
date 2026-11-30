# Stem separation benchmark

Measures, on a real phone, what each way of separating a song costs and how good it is:

| Figure | How it is measured |
|---|---|
| Time | The whole separation, from opening the network to the last sample, and each stage for SCNet |
| Energy | Battery current (Android BatteryManager) × voltage, sampled twice a second inside the app, integrated over the separation, less the idle power measured just before; the same method on every phone |
| Memory | Peak resident memory of the process (VmHWM) |
| Temperature | Hottest CPU core before and during the run (system thermal service) |
| Quality | Global SDR per stem against the true stems; fidelity (the same measure) against a reference variant |

## Variants

| Name | What runs |
|---|---|
| `cpu` | SCNet whole, FP32, CPU (the reference) |
| `hybrid` | SCNet front on CPU, decoder on NPU |
| `int8` | SCNet with 8-bit LSTMs, decoder on NPU |
| `int8-cpu` | SCNet with 8-bit LSTMs, all on CPU |
| `spleeter`, `openunmix`, `both` | The other models |
| `NAME@N` | Any of them with N CPU threads, e.g. `hybrid@2` |

## Protocol

1. Charge the phone to 50–90 %, set brightness fixed and low, airplane mode with Wi-Fi on, close other apps.
2. For energy, measure unplugged over Wi-Fi adb:
   ```
   adb tcpip 5555
   adb connect PHONE_IP:5555
   ```
   then unplug the cable. On power the current is not what the phone draws, and the runner marks such energy invalid.
3. Install the debug app and its test APK; put the models in the app (`files/stems/`).
4. Run at least 3 repetitions. The runner waits before each run until the CPU is at or below `--max-ap`, and interleaves the variants so that heat and battery
   drift spread over all of them. Report the mean and standard deviation, and say which phone, Android version and app version.

```
python tools/bench/run_bench.py --serial PHONE_IP:5555 --songs DATASET --variants cpu,hybrid,int8 --repeats 3 --out results
python tools/bench/run_bench.py --report-only --out results    # report.md and report.tex again
```

## The five-device study (standard.json)

Devices and the labels to use: Motorola Edge (2020) `moto`, Galaxy S24 Ultra `s24`, Galaxy Tab A9 `taba9`, Huawei MatePad SE 11 `huawei`,
Lenovo Xiaoxin Pad Pro GT `lenovo`.

Fixed for all: the song (Phil Collins, "In the Air Tonight (2015 Remaster)", TIDAL track 55172078, FLAC 16-bit 44.1 kHz, 336 s), the app version, the model files
(their hashes are printed by `setup_device.py`), 4 CPU threads, 3 interleaved repetitions, start below 40 degrees (battery at or below 33 where the CPU
temperature is not reported), 15 s of idle power before each run, battery 50 to 90 %, unplugged over Wi-Fi adb. SCNet runs only with 7 GB of memory or more.

For each device:

```
python tools/bench/setup_device.py --serial SERIAL                 # app, test APK and the same models, checked by hash
# on the device: sign in to TIDAL (lossless quality), screen brightness fixed, airplane mode with Wi-Fi on
adb -s SERIAL tcpip 5555
adb connect DEVICE_IP:5555                                          # then unplug
python tools/bench/run_bench.py --serial DEVICE_IP:5555 --standard tools/bench/standard.json --label LABEL --out bench-results
```

When all are done:

```
python tools/bench/run_bench.py --combine --standard tools/bench/standard.json --out bench-results
```

The runner captures the song on a device the first time, checks that it is the study's track and warns when its audio differs (another quality or master).
Fidelity across devices is measured against the S24 Ultra's SCNet FP32 stems. One song gives a fair comparison of time, energy and memory; it says little about
quality in general, which needs a dataset with true stems (see above).

## Songs

- **With true stems (SDR):** `DATASET/NAME/mixture.wav` with `vocals.wav`, `drums.wav`, `bass.wav`, `other.wav` (16-bit, 44.1 kHz), the layout of MUSDB18-HQ's
  test songs. MUSDB18 is for research and education; check its terms before using it in a paper.
- **Without true stems (time, energy, fidelity only):** any `NAME.wav`, or capture a song on the phone and name it with `--on-phone`:
  ```
  adb shell am instrument -w -e class io.github.lnrdo.mytidal.PaperBenchTest -e action capture -e name song1 -e query Artist_Title -e seconds 60 \
      io.github.lnrdo.mytidal.test/androidx.test.runner.AndroidJUnitRunner
  ```
  A captured song is for measuring on your own phone; do not publish its audio.

## Notes for a paper

- Say how long the separated audio is; time and energy are reported per minute of audio.
- SCNet needs about 2.5 GB: it is skipped on phones with less than 7 GB unless `--force` is given, and may then be killed.
- The timed run writes the stems to the phone as they come (as the app does); `--no-quality` skips that.
- The phone's current sensor is coarse (often updated about once a second): use songs of a minute or more.
