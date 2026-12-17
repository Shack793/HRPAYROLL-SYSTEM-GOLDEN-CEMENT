import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";

/** A stand-in for the browser's sound system that records each note's loudest point and whether sound was resumed. */
class FakeAudio {
  static made: FakeAudio[] = [];
  state: "suspended" | "running" = "suspended";
  currentTime = 0;
  destination = {};
  peaks: number[] = [];
  resumed = 0;
  constructor() { FakeAudio.made.push(this); }
  resume() { this.resumed++; this.state = "running"; return Promise.resolve(); }
  createDynamicsCompressor() {
    const p = () => ({ value: 0 });
    return { threshold: p(), knee: p(), ratio: p(), attack: p(), release: p(), connect: () => undefined };
  }
  createOscillator() {
    return { type: "sine", frequency: { value: 0 }, connect: (n: unknown) => n, start: () => undefined, stop: () => undefined };
  }
  createGain() {
    const self = this;
    return {
      gain: {
        setValueAtTime: () => undefined,
        exponentialRampToValueAtTime(v: number) { if (v > 0.01) self.peaks.push(v); },
      },
      connect: (n: unknown) => n,
    };
  }
}

const store = new Map<string, string>();

beforeEach(() => {
  vi.resetModules();
  FakeAudio.made = [];
  store.clear();
  vi.stubGlobal("localStorage", {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
  });
  vi.stubGlobal("window", { AudioContext: FakeAudio });
});

afterEach(() => vi.unstubAllGlobals());

describe("the new-message sound", () => {
  it("rings loud: three rising bell notes, twice, far louder than the old chime", async () => {
    const { chime } = await import("./chat");
    chime();
    const a = FakeAudio.made[0];
    // 3 notes × 2 rounds, each with its octave and twelfth: 18 tones.
    expect(a.peaks).toHaveLength(18);
    expect(Math.max(...a.peaks)).toBeGreaterThanOrEqual(0.6);
    expect(a.resumed).toBe(1);
  });

  it("rings once for a burst of messages", async () => {
    const { chime } = await import("./chat");
    chime();
    chime();
    chime();
    expect(FakeAudio.made[0].peaks).toHaveLength(18);
  });

  it("stays quiet when sound is turned off on Live Chat, but the preview still plays", async () => {
    const { chime, setSound } = await import("./chat");
    setSound(false);
    chime();
    expect(FakeAudio.made).toHaveLength(0);
    chime(true);
    expect(FakeAudio.made[0].peaks).toHaveLength(18);
  });

  it("opens sound on the first click, so the first message is heard", async () => {
    const { unlockSound } = await import("./chat");
    unlockSound();
    expect(FakeAudio.made[0].state).toBe("running");
    unlockSound();
    expect(FakeAudio.made).toHaveLength(1);
    expect(FakeAudio.made[0].resumed).toBe(1);
  });
});
