/**
 * TiltBackground - Efek background paralaks halus ala Telegram (Android Only)
 * Konfigurasi:
 * - maxOffsetPx: 42 (sesuai overscan JPG/PNG agar tepi tidak bocor)
 * - smoothing: 0.30
 */

export class TiltBackground {
  constructor(element, options = {}) {
    this.element = element;
    this.maxOffsetPx = options.maxOffsetPx ?? 42;
    this.smoothing = options.smoothing ?? 0.30;
    this.deadzone = options.deadzone ?? 0.08;
    this.sensitivity = options.sensitivity ?? 3.5;

    this.targetX = 0;
    this.targetY = 0;
    this.currentX = 0;
    this.currentY = 0;

    this.enabled = false;
    this.rafId = null;

    this._onMotion = this._onMotion.bind(this);
    this._update = this._update.bind(this);

    if (this.element) {
      this._applyOverscan();
    }
  }

  /**
   * Memastikan tepi background JPG/PNG tidak bocor saat digeser hingga maxOffsetPx
   */
  _applyOverscan() {
    const px = this.maxOffsetPx;
    this.element.style.position = "fixed";
    this.element.style.inset = `-${px}px`;
    this.element.style.width = `calc(100% + ${px * 2}px)`;
    this.element.style.height = `calc(100% + ${px * 2}px)`;
    this.element.style.objectFit = "cover";
    this.element.style.willChange = "transform";
    this.element.style.pointerEvents = "none";
  }

  /**
   * Aktifkan sensor akselerometer (DeviceMotionEvent) untuk Android.
   */
  enableSensor() {
    if (typeof DeviceMotionEvent === "undefined") return false;
    window.addEventListener("devicemotion", this._onMotion, { passive: true });
    this.start();
    return true;
  }

  disable() {
    window.removeEventListener("devicemotion", this._onMotion);
    this.stop();
    this.targetX = 0;
    this.targetY = 0;
    this.currentX = 0;
    this.currentY = 0;
    this._render();
  }

  start() {
    if (this.enabled) return;
    this.enabled = true;
    this.rafId = requestAnimationFrame(this._update);
  }

  stop() {
    this.enabled = false;
    if (this.rafId !== null) {
      cancelAnimationFrame(this.rafId);
      this.rafId = null;
    }
  }

  _onMotion(e) {
    const acc = e.acceleration || e.accelerationIncludingGravity;
    if (!acc) return;

    const rawX = acc.x || 0;
    const rawY = acc.y || 0;

    // Deadzone agar getaran mikro saat HP diam tidak membuat layar bergetar
    const x = Math.abs(rawX) < this.deadzone ? 0 : rawX;
    const y = Math.abs(rawY) < this.deadzone ? 0 : rawY;

    // Arah berlawanan tipis untuk efek kedalaman paralaks
    this.targetX = Math.max(-1, Math.min(1, -x / this.sensitivity)) * this.maxOffsetPx;
    this.targetY = Math.max(-1, Math.min(1, y / this.sensitivity)) * this.maxOffsetPx;
  }

  _update() {
    if (!this.enabled) return;

    this.currentX += (this.targetX - this.currentX) * this.smoothing;
    this.currentY += (this.targetY - this.currentY) * this.smoothing;

    this._render();
    this.rafId = requestAnimationFrame(this._update);
  }

  _render() {
    if (!this.element) return;
    const x = this.currentX.toFixed(2);
    const y = this.currentY.toFixed(2);
    this.element.style.transform = `translate3d(${x}px, ${y}px, 0)`;
  }

  getOffset() {
    return { x: this.currentX, y: this.currentY };
  }
}
