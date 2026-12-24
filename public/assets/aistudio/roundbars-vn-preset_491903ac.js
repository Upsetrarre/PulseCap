/**
 * Konfigurasi sesuai roundbars-vn-preset.json
 */
const PRESET_CONFIG = {
  barCount: 72,
  sensitivity: 0.9,
  barWidthPx: 3.0,
  scrollSpeedPtPerFrame: 2,
  silenceThreshold: 0.015,
  smoothing: 0.6,
  fftSize: 2048,
};

/**
 * 1. AudioEngine: Menangkap sampel waveform time-domain dari <audio> atau Mikrofon
 */
class AudioEngine {
  constructor(fftSize = PRESET_CONFIG.fftSize) {
    this.ctx = null;
    this.analyser = null;
    this.source = null;
    this.stream = null;
    this.fftSize = fftSize;
    this.timeData = null;
  }

  ensureContext() {
    if (!this.ctx) {
      const AudioCtx = window.AudioContext || window.webkitAudioContext;
      this.ctx = new AudioCtx();
      this.analyser = this.ctx.createAnalyser();
      this.analyser.fftSize = this.fftSize;
      this.analyser.smoothingTimeConstant = 0; // smoothing di-handle manual di DSP
      this.timeData = new Float32Array(this.analyser.fftSize);
    }
    if (this.ctx.state === "suspended") {
      this.ctx.resume();
    }
  }

  // Sambungkan ke elemen HTML <audio> atau <video>
  connectMediaElement(mediaEl) {
    this.disconnect();
    this.ensureContext();
    this.source = this.ctx.createMediaElementSource(mediaEl);
    this.source.connect(this.analyser);
    this.analyser.connect(this.ctx.destination);
  }

  // Sambungkan ke Mikrofon
  async connectMic() {
    this.disconnect();
    this.ensureContext();
    this.stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    this.source = this.ctx.createMediaStreamSource(this.stream);
    this.source.connect(this.analyser);
    // Jangan connect ke destination agar tidak feedback
  }

  // Ambil buffer time-domain terbaru (-1.0 sampai 1.0)
  getTimeDomainData() {
    if (!this.analyser || !this.timeData) return null;
    this.analyser.getFloatTimeDomainData(this.timeData);
    return this.timeData;
  }

  disconnect() {
    if (this.source) {
      try { this.source.disconnect(); } catch (_) {}
      this.source = null;
    }
    if (this.stream) {
      this.stream.getTracks().forEach((t) => t.stop());
      this.stream = null;
    }
  }
}

/**
 * 2. WaveformDSP: RMS + Noise Gate + Smoothing + Scrolling History Buffer (Kanan -> Kiri)
 * Tanpa alokasi memori per frame (zero GC overhead).
 */
class WaveformDSP {
  constructor(config = PRESET_CONFIG) {
    this.config = { ...config };
    this.history = new Float32Array(this.config.barCount);
    this.smoothedLevel = 0;
  }

  setBarCount(count) {
    if (count === this.config.barCount) return;
    this.config.barCount = count;
    this.history = new Float32Array(count);
  }

  /**
   * Proses satu frame sampel audio menjadi array tinggi batang [0.0 .. 1.0]
   * @param {Float32Array|null} samples - Buffer PCM (-1.0 .. 1.0)
   * @returns {Float32Array} Array panjang barCount (index 0 = kiri, akhir = kanan)
   */
  processFrame(samples) {
    let rawRms = 0;

    if (samples && samples.length > 0) {
      let sumSq = 0;
      for (let i = 0; i < samples.length; i++) {
        const s = samples[i];
        sumSq += s * s;
      }
      rawRms = Math.sqrt(sumSq / samples.length);
    }

    // Noise gate: diam total jika di bawah ambang senyap
    let gated = rawRms < this.config.silenceThreshold ? 0 : rawRms;

    // Normalisasi & sensitivitas (clamp 0..1)
    let target = Math.min(1, gated * 3.8 * this.config.sensitivity);

    // Temporal smoothing (lerp)
    const alpha = 1 - Math.min(0.95, Math.max(0.05, this.config.smoothing));
    this.smoothedLevel += (target - this.smoothedLevel) * alpha;

    // Pastikan benar-benar 0 saat sangat kecil (untuk state titik datar)
    if (this.smoothedLevel < 0.002) {
      this.smoothedLevel = 0;
    }

    // Geser history ke kiri dan masukkan nilai baru dari kanan
    const speed = Math.max(1, Math.min(this.history.length, this.config.scrollSpeedPtPerFrame | 0));
    this.history.copyWithin(0, speed);
    const fillStart = this.history.length - speed;
    for (let i = fillStart; i < this.history.length; i++) {
      this.history[i] = this.smoothedLevel;
    }

    return this.history;
  }

  reset() {
    this.history.fill(0);
    this.smoothedLevel = 0;
  }
}

/* ==================== CONTOH PEMAKAIAN ==================== */
const audioEngine = new AudioEngine(PRESET_CONFIG.fftSize);
const dsp = new WaveformDSP(PRESET_CONFIG);

// Contoh saat user pilih file <audio id="player">
// audioEngine.connectMediaElement(document.getElementById("player"));

// Atau saat pakai mikrofon:
// await audioEngine.connectMic();

function updateLoop() {
  const samples = audioEngine.getTimeDomainData();
  const bars = dsp.processFrame(samples); // Float32Array(72) bernilai 0.0 - 1.0

  // Tinggal gambar `bars[0..71]` ke Canvas / WebGL kamu
  // Contoh: kalau bars[i] === 0 -> gambar titik kecil, kalau > 0 -> gambar RoundBar simetris

  requestAnimationFrame(updateLoop);
}
