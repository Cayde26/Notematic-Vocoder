# Notematic Vocoder

<div align="center">

[![Modrinth Downloads](https://img.shields.io/modrinth/dt/notematic-vocoder?style=for-the-badge&logo=modrinth&color=24b47e)](https://modrinth.com/plugin/notematic-vocoder)
[![Minecraft Version Support](https://img.shields.io/badge/Minecraft-1.20.6%20--%201.26.x-blue?style=for-the-badge&logo=minecraft)](https://www.minecraft.net/)
[![Server Software](https://img.shields.io/badge/Platform-Paper%20%7C%20Purpur%20%7C%20Spigot-gold?style=for-the-badge)](https://papermc.io)
[![License](https://img.shields.io/badge/License-MIT-orange?style=for-the-badge)](#)

A unique Minecraft Java plugin that translates real-time text input into simulated human speech using in-game note block sounds and playsound events.

</div>

---

> [!IMPORTANT]
> **Prerequisite:** This plugin requires **[Notematic Player](https://github.com/cayde26/Notematic-Player)** to be installed and active on the server. It uses the Notematic Player engine to schedule notes, parse structures, and handle packet playback.

Inspired by **Mark Rober's "Talking Piano"**, which recreates human speech frequencies on an acoustic piano, Notematic Vocoder analyzes speech audio, extracts formant frequencies, and dynamically triggers Minecraft sound effects to vocalize text directly in-game.

---

## Key Features

* 🗣️ **Real-Time Speech Synthesis:** Generate vocoded note block speech in real-time using `/<cmd> <prompt>`.
* 🎼 **6-Octave Voice Range:** Intelligently maps overlapping frequencies across 5 note block instruments (Bass, Guitar, Harp, Flute, Bell) to bypass Minecraft's default 2-octave limit.
* 🎚️ **Full DSP Pipeline:** Runs Short-Time Fourier Transforms (STFT), formant-tracking filters, and sibilant/plosive consonant classifiers (using zero-crossing rate and flatness).
* 🌍 **Custom Accent Locales & Voices:** Choose between male/female voices and various pronunciation accents (e.g. English, Spanish, French, Japanese, Australian, Chinese) via Google's TTS API.
* ⚡ **Zero-Lag Caching:** Automatically caches generated speech files so repeated phrases play back instantly without contacting the API.
* 📦 **100% Server-Side:** No mods or custom client-side resource packs required. Compatible with vanilla clients.

---

## How It Works: The Octave Bypass Logic

### The 2-Octave Minecraft Note Block Limit
In vanilla Minecraft, note blocks are physically limited to 2 octaves (24 semitones), covering MIDI notes 54 to 78 ($F\#3$ to $F\#5$) using a pitch scale between `0.5` and `2.0`. A typical human voice spans frequencies well beyond this. Producing intelligible vowel formants and consonant definitions requires a significantly wider frequency spectrum.

### The 6-Octave Instrument-Bypass Solution
To overcome this limit, **Notematic Vocoder** maps different frequency bands to different note block instruments. By stacking 5 instruments that cover overlapping 2-octave ranges, the plugin extends the playable scale to **6 full octaves (72 semitones)**, spanning MIDI notes 30 to 102:

| Instrument | MIDI Range | Pitch Center (Pitch = 1.0) | Pitch Formula (MIDI $m$) |
| :--- | :--- | :--- | :--- |
| **Bass** | 30 - 54 | MIDI 42 ($F\#2$) | $2^{(m - 42) / 12}$ |
| **Guitar** | 42 - 66 | MIDI 54 ($F\#3$) | $2^{(m - 54) / 12}$ |
| **Harp** | 54 - 78 | MIDI 66 ($F\#5$) | $2^{(m - 66) / 12}$ |
| **Flute** | 66 - 90 | MIDI 78 ($F\#6$) | $2^{(m - 78) / 12}$ |
| **Bell** | 78 - 102 | MIDI 90 ($F\#7$) | $2^{(m - 90) / 12}$ |

When the vocoder determines a target frequency (in Hz) that needs to be played, it:
1. Converts the frequency to a MIDI float: $m = 69 + 12 \log_2(f / 440)$
2. Shifts the pitch down by 8 semitones if the player's voice preference is set to `male` to add vocal depth.
3. Selects the instrument whose octave center is closest to $m$.
4. Calculates the exact pitch multiplier relative to that instrument's center frequency: $\text{pitch} = 2^{(m - m_{\text{center}}) / 12}$.
5. Plays the note using that instrument, allowing notes from deep bass to high-frequency bells to form vowels and tones.

---

## Commands & Permissions

### Command Aliases & Variants
You can use any of the following base commands interchangeably:
* `/vocoder` (Primary)
* `/speech` (Alias)
* `/vocode` (Alias)

### Command Quick Reference

| Command | Description | Permission | Default |
| :--- | :--- | :--- | :--- |
| `/<cmd> <prompt>` | Generates speech for the input text and plays it back. | `notematicvocoder.use` | Everyone |
| `/<cmd> settings` | Displays your active preferences and global settings. | `notematicvocoder.use` | Everyone |
| `/<cmd> settings voice <male\|female>` | Sets your personal voice preference. | `notematicvocoder.use` | Everyone |
| `/<cmd> settings <language\|lang> <code>` | Sets your pronunciation accent (e.g. `en`, `es`, `fr`, `zh`, `en-AU`). | `notematicvocoder.use` | Everyone |
| `/<cmd> settings default-voice <voice>` | Updates the global default voice preference (Admin). | `notematicvocoder.admin` | OP |
| `/<cmd> settings default-language <code>` | Updates the global default language accent (Admin). | `notematicvocoder.admin` | OP |
| `/<cmd> toggle` | Globally enables/disables vocoder access for non-admins (Admin). | `notematicvocoder.admin` | OP |

---

## Configuration

A default config is generated on startup inside the plugin folder:
```yaml
# Notematic Vocoder Configuration
default-voice: "female"
default-lang: "en"
non-admin-use-enabled: true
```
