"""
Benchmarks stem separation on a phone: time, energy, memory, temperature and quality of each variant, over songs and repetitions. See README.md for the
protocol. Needs adb, the debug app with its test APK installed (PaperBenchTest) and the models on the phone; numpy for the quality figures.

    python run_bench.py --songs DIR --variants cpu,hybrid,int8 --repeats 3 --out results
    python run_bench.py --report-only --out results

DIR holds either NAME.wav files, or NAME/mixture.wav with vocals.wav, drums.wav, bass.wav and other.wav beside it (the true stems: then SDR is measured).
All WAVs are 16-bit PCM at 44.1 kHz. Songs already on the phone (captured with PaperBenchTest) are named with --on-phone NAME[,NAME].
"""
import argparse
import csv
import json
import math
import os
import re
import statistics
import subprocess
import sys
import threading
import time
import wave

PACKAGE = "io.github.lnrdo.mytidal"
RUNNER = PACKAGE + ".test/androidx.test.runner.AndroidJUnitRunner"
STEMS = ["vocals", "drums", "bass", "other"]

VARIANTS = {
    "cpu": dict(model="scnet", npu="false", fast="false"),        # SCNet whole, FP32, on the CPU: the reference
    "hybrid": dict(model="scnet", npu="true", fast="false"),      # front on the CPU, decoder on the NPU
    "int8": dict(model="scnet", npu="true", fast="true"),         # 8-bit LSTMs, decoder on the NPU
    "int8-cpu": dict(model="scnet", npu="false", fast="true"),    # 8-bit LSTMs, all on the CPU
    "spleeter": dict(model="spleeter", npu="true", fast="false"),
    "openunmix": dict(model="openunmix", npu="false", fast="false"),
    "both": dict(model="both", npu="true", fast="false"),
}

FIELDS = ["time", "throttle_ratio", "first_third_ms", "last_third_ms", "thermal_status_max", "rested_s", "device", "soc", "android", "ram_gb", "app_version", "brightness", "input_sha256", "input_quality", "energy_source", "song", "variant", "repeat", "where", "audio_s", "total_s", "s_per_audio_min", "open_s", "energy_j", "idle_w", "net_energy_j",
          "net_j_per_audio_min", "mean_w", "peak_rss_mb", "ap_start_c", "ap_max_c", "battery_c", "plugged", "energy_valid", "stages",
          "sdr_vocals", "sdr_drums", "sdr_bass", "sdr_other", "fidelity_db"]


# Switches added to a variant with "+", to compare an optimisation against the baseline, e.g. "int8+pace".
MODIFIERS = {"spin": ("spin", "true"), "burst": ("npuMode", "burst"), "pace": ("pace", "true")}


def variant(name):
    name, *extras = name.split("+")
    base, _, threads = name.partition("@")
    if base not in VARIANTS:
        sys.exit(f"unknown variant {base}; one of {', '.join(VARIANTS)} (optionally @THREADS)")
    options = dict(VARIANTS[base])
    if threads:
        options["threads"] = threads
    for extra in extras:
        if extra not in MODIFIERS:
            sys.exit(f"unknown switch +{extra}; one of {', '.join(MODIFIERS)}")
        key, value = MODIFIERS[extra]
        options[key] = value
    return options


class Phone:
    def __init__(self, serial):
        self.base = ["adb"] + (["-s", serial] if serial else [])
        self.name = (self.shell("getprop ro.product.manufacturer").strip() + " " + self.shell("getprop ro.product.model").strip()).strip()
        self.chip = self.shell("getprop ro.soc.model").strip() or self.shell("getprop ro.board.platform").strip()
        total = re.search(r"MemTotal:\s+(\d+)", self.shell("cat /proc/meminfo"))
        self.memory_gb = int(total.group(1)) / 1e6 if total else 0

    def run(self, *args, timeout=60, binary=False):
        done = subprocess.run(self.base + list(args), capture_output=True, timeout=timeout)
        return done.stdout if binary else done.stdout.decode("utf-8", "replace")

    def shell(self, command, timeout=60):
        return self.run("shell", command, timeout=timeout)

    def plugged(self):
        return any(line.strip().endswith("powered: true") for line in self.shell("dumpsys battery").splitlines())

    def battery(self):
        """The level (percent), the charge counter (uAh) and the voltage (V) that the system reports."""
        text = self.shell("dumpsys battery")

        def number(label):
            found = re.search(label + r":\s*(-?\d+)", text)
            return int(found.group(1)) if found else None

        voltage = number("voltage")
        return number("level"), number("Charge counter"), voltage / 1000 if voltage else None

    def temperatures(self):
        """The hottest CPU core and the battery, in degrees Celsius, from the system's thermal service."""
        text = self.shell("dumpsys thermalservice")
        current = text.split("Current temperatures from HAL", 1)[-1].split("Current cooling", 1)[0]
        cpu, battery = [], []
        for value, kind in re.findall(r"mValue=(-?[\d.]+), mType=(\d+)", current):
            degrees = float(value)
            if not 0 < degrees < 150:  # some tablets report -274 for sensors that they do not have
                continue
            if kind == "0":
                cpu.append(degrees)
            elif kind == "2":
                battery.append(degrees)
        if not battery:
            found = re.search(r"^\s*temperature:\s*(\d+)", self.shell("dumpsys battery"), re.M)
            if found:
                battery.append(int(found.group(1)) / 10)
        return (max(cpu) if cpu else float("nan"), battery[0] if battery else float("nan"))


def cool(phone, limit, timeout, battery_limit=33.0):
    """Waits until the hottest CPU core is at or below limit; on a phone that does not report it, until the battery is at or below battery_limit."""
    began = time.time()
    while True:
        cpu, battery = phone.temperatures()
        ready = battery <= battery_limit if math.isnan(cpu) else cpu <= limit
        if ready or (math.isnan(cpu) and math.isnan(battery)) or time.time() - began > timeout:
            return cpu, battery
        time.sleep(15)


def wav_stereo(path):
    import numpy as np
    with wave.open(path, "rb") as w:
        assert w.getsampwidth() == 2 and w.getframerate() == 44100, f"{path}: 16-bit at 44.1 kHz expected"
        data = np.frombuffer(w.readframes(w.getnframes()), dtype="<i2").astype(np.float64) / 32768.0
        data = data.reshape(-1, w.getnchannels())
    return data if data.shape[1] == 2 else np.repeat(data, 2, axis=1)


def sdr(truth, estimate):
    """10 log10(|s|^2 / |s - estimate|^2) over both channels and the whole song, the global SDR of the Music Demixing Challenge."""
    import numpy as np
    n = min(len(truth), len(estimate))
    s, e = truth[:n], estimate[:n]
    return float(10 * np.log10((np.sum(s ** 2) + 1e-9) / (np.sum((s - e) ** 2) + 1e-9)))


def pull_stems(phone, folder):
    import numpy as np
    os.makedirs(folder, exist_ok=True)
    stems = {}
    for stem in STEMS:
        channels = []
        for c in (0, 1):
            raw = phone.run("exec-out", f"run-as {PACKAGE} cat files/bench/out/{stem}_{c}.f32", timeout=300, binary=True)
            channels.append(np.frombuffer(raw, dtype="<f4"))
        n = min(len(channels[0]), len(channels[1]))
        stems[stem] = np.stack([channels[0][:n], channels[1][:n]], axis=1).astype(np.float64)
        np.save(os.path.join(folder, stem + ".npy"), stems[stem].astype(np.float32))
    return stems


def find_songs(args):
    songs = []
    if args.songs:
        for entry in sorted(os.listdir(args.songs)):
            path = os.path.join(args.songs, entry)
            if os.path.isdir(path) and os.path.exists(os.path.join(path, "mixture.wav")):
                truth = {s: os.path.join(path, s + ".wav") for s in STEMS}
                songs.append((safe(entry), os.path.join(path, "mixture.wav"), truth if all(map(os.path.exists, truth.values())) else None))
            elif entry.lower().endswith(".wav"):
                songs.append((safe(entry[:-4]), path, None))
    for name in filter(None, (args.on_phone or "").split(",")):
        songs.append((safe(name), None, None))
    if not songs:
        sys.exit("no songs: give --songs DIR or --on-phone NAME")
    return songs


def safe(name):
    return re.sub(r"[^A-Za-z0-9._-]+", "_", name)[:60]


def push(phone, name, path):
    phone.run("push", os.path.abspath(path), "/data/local/tmp/bench_in.wav", timeout=600)
    phone.shell(f"run-as {PACKAGE} sh -c 'mkdir -p files/bench/in && cp /data/local/tmp/bench_in.wav files/bench/in/{name}.wav'")
    phone.shell("rm -f /data/local/tmp/bench_in.wav")


def one_run(phone, args, song, label, repeat, sampler_wanted):
    name, _, truth = song
    options = variant(label)
    ap, battery = cool(phone, args.max_ap, args.cool_timeout)
    plugged = phone.plugged()
    phone.run("logcat", "-c")
    extras = " ".join(f"-e {k} {v}" for k, v in options.items())
    keep = "true" if args.quality else "false"
    peaks = [ap]
    stop = threading.Event()

    def watch():
        while not stop.wait(5):
            peaks.append(phone.temperatures()[0])

    watcher = threading.Thread(target=watch, daemon=True)
    watcher.start()
    idle = args.idle_seconds if sampler_wanted else 0
    output = phone.shell(f"am instrument -w -e class {PACKAGE}.PaperBenchTest -e name {name} -e keep {keep} -e idle {idle} {extras} {RUNNER}", timeout=args.run_timeout)
    stop.set()
    watcher.join(timeout=10)
    log = phone.run("logcat", "-d", "-v", "epoch", "-s", "PaperBench")
    found = re.search(r"RESULT (\{.*\})", log)
    if "OK (1 test)" not in output or not found:
        print(f"    failed: {output.strip().splitlines()[-3:] if output.strip() else 'no output'}")
        return None
    result = json.loads(found.group(1))
    audio = result["audio_seconds"]
    total = result["total_ms"] / 1000
    row = dict(time=time.strftime("%Y-%m-%d %H:%M:%S"), device=phone.name, song=name, variant=label, repeat=repeat, where=result["where"], audio_s=round(audio, 1),
               total_s=round(total, 2), s_per_audio_min=round(total / audio * 60, 2), open_s=round(result["open_ms"] / 1000, 2), peak_rss_mb=result["peak_rss_mb"],
               ap_start_c="" if math.isnan(ap) else ap, ap_max_c=max(p for p in peaks if not math.isnan(p)) if any(not math.isnan(p) for p in peaks) else "", battery_c=battery,
               plugged=plugged or result.get("on_power", False), energy_valid="energy_j" in result and not (plugged or result.get("on_power", False)), stages=json.dumps(result.get("stages", {})),
               soc=phone.chip or result.get("soc"), android=result.get("android"), ram_gb=result.get("ram_gb"), app_version=result.get("app_version"), brightness=phone.shell("settings get system screen_brightness").strip(),
               input_sha256=result.get("input_sha256", "")[:16], input_quality=result.get("input_quality"),
               throttle_ratio=round(result.get("throttle_ratio", 1.0), 3), first_third_ms=round(result.get("first_third_ms", 0)), last_third_ms=round(result.get("last_third_ms", 0)),
               thermal_status_max=result.get("thermal_status_max"), rested_s=round(result.get("rested_ms", 0) / 1000, 1))
    if "energy_j" in result:
        net = result["net_energy_j"]
        row.update(energy_source="BatteryManager", energy_j=round(result["energy_j"], 1), idle_w=round(result["idle_w"], 3), net_energy_j=round(net, 1),
                   net_j_per_audio_min=round(net / audio * 60, 1), mean_w=round(result["mean_w"], 2))
    if args.quality:
        stems = pull_stems(phone, os.path.join(args.out, "stems", f"{name}__{label}__{repeat}"))
        if truth:
            for s in STEMS:
                row["sdr_" + s] = round(sdr(wav_stereo(truth[s]), stems[s]), 2)
        reference = os.path.join(args.out, "stems", f"{name}__{args.reference}__1")
        if label != args.reference and os.path.isdir(reference):
            import numpy as np
            full = np.concatenate([np.load(os.path.join(reference, s + ".npy")) for s in STEMS])
            mine = np.concatenate([stems[s] for s in STEMS])
            row["fidelity_db"] = round(sdr(full.astype(np.float64), mine), 2)
    return row


def mean_std(values):
    values = [float(v) for v in values if v not in ("", None)]
    if not values:
        return None, None
    return statistics.mean(values), statistics.stdev(values) if len(values) > 1 else 0.0


def report(out):
    path = os.path.join(out, "runs.csv")
    rows = list(csv.DictReader(open(path, encoding="utf-8")))
    labels = list(dict.fromkeys(r["variant"] for r in rows))
    devices = list(dict.fromkeys(r["device"] for r in rows))
    columns = [("Throttle ratio", "throttle_ratio", 2), ("s / min audio", "s_per_audio_min", 1), ("J / min audio", "net_j_per_audio_min", 0), ("Peak RSS MB", "peak_rss_mb", 0), ("Max CPU °C", "ap_max_c", 1),
               ("SDR vocals", "sdr_vocals", 2), ("SDR drums", "sdr_drums", 2), ("SDR bass", "sdr_bass", 2), ("SDR other", "sdr_other", 2), ("Fidelity dB", "fidelity_db", 1)]
    text, latex = [], []
    for device in devices:
        table = []
        for label in labels:
            chosen = [r for r in rows if r["variant"] == label and r["device"] == device]
            if not chosen:
                continue
            cells = [label, str(len(chosen))]
            for _, key, digits in columns:
                values = [r[key] for r in chosen if not (key == "net_j_per_audio_min" and r["energy_valid"] != "True")]
                m, s = mean_std(values)
                cells.append("–" if m is None else f"{m:.{digits}f} ± {s:.{digits}f}")
            table.append(cells)
        header = ["Variant", "Runs"] + [c[0] for c in columns]
        text.append(f"### {device}\n\n| " + " | ".join(header) + " |\n|" + "---|" * len(header) + "\n" + "\n".join("| " + " | ".join(row) + " |" for row in table))
        latex.append("% " + device + "\n\\begin{tabular}{l" + "r" * (len(header) - 1) + "}\n\\hline\n" + " & ".join(header).replace("°", "$^\\circ$") + " \\\\\n\\hline\n" +
                     "\n".join(" & ".join(c.replace("±", "$\\pm$").replace("–", "--") for c in row) + " \\\\" for row in table) + "\n\\hline\n\\end{tabular}")
    note = ("\nEnergy is the battery's current × voltage (Android's BatteryManager, in the app) integrated over the separation, less the idle power measured just "
            "before, and counts only runs with the phone unplugged. SDR is the global SDR against the true stems; fidelity is the same measure against the reference variant's output. Mean ± standard deviation.\n")
    open(os.path.join(out, "report.md"), "w", encoding="utf-8").write("\n\n".join(text) + "\n" + note)
    open(os.path.join(out, "report.tex"), "w", encoding="utf-8").write("\n\n".join(latex) + "\n")
    print("\n\n".join(text))


def prepare_standard(phone, standard):
    """Checks the phone against the study's protocol, and captures the study's song on it when it is not there yet."""
    version = re.search(r"versionName=(\S+)", phone.shell(f"dumpsys package {PACKAGE}"))
    if not version or version.group(1) != standard["app_version"]:
        sys.exit(f"the phone has app {version.group(1) if version else 'none'}; the study uses {standard['app_version']}: run setup_device.py")
    level, _, _ = phone.battery()
    low, high = standard["battery_percent"]
    if level is not None and not low <= level <= high:
        print(f"WARNING: battery at {level}%, the protocol asks {low}-{high}%")
    name = standard["name"]
    read = f"run-as {PACKAGE} cat files/bench/in/{name}.json 2>/dev/null"
    meta_text = phone.shell(read)
    if not meta_text.strip().startswith("{"):
        print(f"capturing '{standard['query']}' on this phone (signed in to TIDAL, on Wi-Fi) ...")
        extras = f"-e action capture -e name {name} -e query {standard['query'].replace(' ', '_')}"
        if standard.get("track_id"):
            extras += f" -e trackId {standard['track_id']}"
        output = phone.shell(f"am instrument -w -e class {PACKAGE}.PaperBenchTest {extras} {RUNNER}", timeout=900)
        meta_text = phone.shell(read)
        if not meta_text.strip().startswith("{"):
            sys.exit("the capture failed: " + output[-800:])
    meta = json.loads(meta_text)
    print(f"input: {meta['title']} ({meta['trackId']}), {meta['quality']}, {meta['frames'] / 44100:.1f} s, sha256 {meta['sha256'][:16]}")
    if standard.get("track_id") and meta["trackId"] != standard["track_id"]:
        sys.exit("the song on the phone is another track: remove files/bench/in and run again")
    expected = standard.get("input_sha256")
    if expected and meta["sha256"][:16] != expected[:16]:
        print("WARNING: this phone's audio differs from the study's (other quality or master): its runs are marked by their hash")


def combine(out, standard_path):
    """Every phone's runs in one runs.csv and one report; with the reference phone's stems, each phone's stems are compared with them."""
    rows = []
    for entry in sorted(os.listdir(out)):
        path = os.path.join(out, entry, "runs.csv")
        if os.path.exists(path):
            rows += list(csv.DictReader(open(path, encoding="utf-8")))
    if not rows:
        sys.exit(f"no runs under {out}")
    standard = json.load(open(standard_path, encoding="utf-8")) if standard_path else {}
    hashes = sorted({r["input_sha256"] for r in rows})
    if len(hashes) > 1:
        print(f"WARNING: {len(hashes)} different inputs among the phones: {hashes}")
    reference = standard.get("reference_label")
    folder = os.path.join(out, reference or "", "stems", f"{standard.get('name')}__{standard.get('reference')}__1")
    if reference and os.path.isdir(folder):
        import numpy as np

        def load(where):
            return np.concatenate([np.load(os.path.join(where, s + ".npy")) for s in STEMS]).astype(np.float64)

        full = load(folder)
        for entry in sorted(os.listdir(out)):
            stems_dir = os.path.join(out, entry, "stems")
            if not os.path.isdir(stems_dir):
                continue
            for run in sorted(os.listdir(stems_dir)):
                _, label, repeat = run.split("__")
                if repeat == "1":
                    print(f"fidelity vs {reference}/{standard['reference']}: {entry} {label}: {sdr(full, load(os.path.join(stems_dir, run))):.1f} dB")
    with open(os.path.join(out, "runs.csv"), "w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=FIELDS)
        writer.writeheader()
        writer.writerows(rows)
    report(out)


def main():
    sys.stdout.reconfigure(encoding="utf-8", errors="replace")  # Windows consoles default to another code page
    p = argparse.ArgumentParser()
    p.add_argument("--serial")
    p.add_argument("--songs", help="folder of WAVs or dataset folders")
    p.add_argument("--on-phone", help="names already in files/bench/in on the phone")
    p.add_argument("--variants", default="cpu,hybrid,int8")
    p.add_argument("--reference", default="cpu", help="the variant that fidelity is measured against")
    p.add_argument("--repeats", type=int, default=3)
    p.add_argument("--out", default="bench-results")
    p.add_argument("--max-ap", type=float, default=40.0, help="start each run when the hottest CPU core is at or below this")
    p.add_argument("--cool-timeout", type=float, default=600)
    p.add_argument("--idle-seconds", type=float, default=15)
    p.add_argument("--run-timeout", type=float, default=3600)
    p.add_argument("--no-energy", action="store_true")
    p.add_argument("--no-quality", dest="quality", action="store_false", help="do not write or pull the stems (faster, no SDR)")
    p.add_argument("--force", action="store_true", help="run SCNet on a phone with less than 7 GB, where it may be killed")
    p.add_argument("--report-only", action="store_true")
    p.add_argument("--standard", help="the study's fixed protocol (standard.json): song, variants, repeats and conditions")
    p.add_argument("--label", help="with --standard, a short name of this phone: results go to OUT/LABEL")
    p.add_argument("--combine", action="store_true", help="one report over every phone's results under OUT")
    args = p.parse_args()
    if args.combine:
        return combine(args.out, args.standard)
    if args.report_only:
        return report(args.out)
    standard = None
    if args.standard:
        standard = json.load(open(args.standard, encoding="utf-8"))
        if not args.label:
            sys.exit("--standard needs --label (a short name for this phone, e.g. s24)")
        args.out = os.path.join(args.out, safe(args.label))
        args.variants = ",".join(standard["variants"])
        args.reference = standard["reference"]
        args.repeats = standard["repeats"]
        args.max_ap = standard["max_ap_c"]
        args.idle_seconds = standard["idle_seconds"]
        args.cool_timeout = standard["cool_timeout_s"]
        args.on_phone = standard["name"]
        args.songs = None
    if args.quality:
        try:
            import numpy  # noqa: F401
        except ImportError:
            sys.exit("numpy is needed for the quality figures: install it, or pass --no-quality")
    labels = [v.strip() for v in args.variants.split(",") if v.strip()]
    if standard and args.reference in labels and VARIANTS[args.reference]["model"] == "scnet" and Phone(args.serial).memory_gb < standard["min_ram_gb_scnet"]:
        args.reference = "spleeter"
    if args.reference in labels:  # the reference runs first, so the others can be compared with it
        labels.insert(0, labels.pop(labels.index(args.reference)))
    for label in labels:
        variant(label)
    phone = Phone(args.serial)
    if phone.memory_gb < 7 and not args.force:
        skipped = [v for v in labels if VARIANTS[v.split("+")[0].partition("@")[0]]["model"] == "scnet"]
        if skipped:
            print(f"{phone.name} has {phone.memory_gb:.1f} GB: skipping SCNet variants {skipped} (use --force to try)")
            labels = [v for v in labels if v not in skipped]
    if standard:
        prepare_standard(phone, standard)
    songs = find_songs(args)
    os.makedirs(args.out, exist_ok=True)
    if not args.no_energy and phone.plugged():
        print("The phone is on power: energy will be recorded but marked invalid. For energy, use adb over Wi-Fi and unplug (see README.md).")
    for name, path, _ in songs:
        if path:
            push(phone, name, path)
    runs = os.path.join(args.out, "runs.csv")
    new = not os.path.exists(runs)
    with open(runs, "a", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(f, fieldnames=FIELDS)
        if new:
            writer.writeheader()
        # Repetitions are interleaved: every variant once, then again, so that slow drift (heat, battery) spreads over all of them.
        for repeat in range(1, args.repeats + 1):
            for song in songs:
                for label in labels:
                    print(f"  {song[0]} · {label} · {repeat}/{args.repeats}", flush=True)
                    row = one_run(phone, args, song, label, repeat, not args.no_energy)
                    if row:
                        writer.writerow(row)
                        f.flush()
                        print(f"    {row['total_s']} s on {row['where']}, {row.get('net_energy_j', '–')} J net, {row['peak_rss_mb']} MB", flush=True)
    report(args.out)


if __name__ == "__main__":
    main()
