package me.cayde26.notematicVocoder;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioInputStream;
import javax.sound.sampled.AudioSystem;

public class SpeechVocoder {

    public static class SongNoteData {
        public String instrument;
        public double note; // Minecraft pitch multiplier (0.5 to 2.0)
        public double volume; // 0.0 to 1.0
        public int when; // Game tick

        public SongNoteData(String instrument, double note, double volume, int when) {
            this.instrument = instrument;
            this.note = note;
            this.volume = volume;
            this.when = when;
        }
    }

    public static class SongData {
        public double tempo = 1.0;
        public List<SongNoteData> notes = new ArrayList<>();
    }

    private static class Peak {
        double frequency;
        double magnitude;

        Peak(double frequency, double magnitude) {
            this.frequency = frequency;
            this.magnitude = magnitude;
        }
    }

    private static class InstrumentMapping {
        String name;
        int minMidi;
        int maxMidi;
        int centerMidi;

        InstrumentMapping(String name, int minMidi, int maxMidi, int centerMidi) {
            this.name = name;
            this.minMidi = minMidi;
            this.maxMidi = maxMidi;
            this.centerMidi = centerMidi;
        }
    }

    // Instrument ranges based on Minecraft Note Block / playsound limits
    private static final List<InstrumentMapping> INSTRUMENTS = List.of(
        new InstrumentMapping("bell", 78, 102, 90),
        new InstrumentMapping("flute", 66, 90, 78),
        new InstrumentMapping("harp", 54, 78, 66),
        new InstrumentMapping("guitar", 42, 66, 54),
        new InstrumentMapping("bass", 30, 54, 42)
    );

    /**
     * Reads a WAV file and returns normalized mono float samples.
     */
    public static float[] readWav(File wavFile) throws Exception {
        AudioInputStream ais = AudioSystem.getAudioInputStream(wavFile);
        AudioFormat format = ais.getFormat();
        
        // Convert input to a uniform PCM format: Mono, 16-bit, Signed, Little-Endian
        AudioFormat targetFormat = new AudioFormat(
            AudioFormat.Encoding.PCM_SIGNED,
            format.getSampleRate(),
            16,
            1, // mono
            2, // frame size
            format.getSampleRate(),
            false // little endian
        );
        
        AudioInputStream targetAis = AudioSystem.getAudioInputStream(targetFormat, ais);
        ByteArrayOutputStream baos = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int bytesRead;
        while ((bytesRead = targetAis.read(buffer)) != -1) {
            baos.write(buffer, 0, bytesRead);
        }
        targetAis.close();
        
        byte[] audioBytes = baos.toByteArray();
        int numSamples = audioBytes.length / 2;
        float[] samples = new float[numSamples];
        for (int i = 0; i < numSamples; i++) {
            int low = audioBytes[2 * i] & 0xFF;
            int high = audioBytes[2 * i + 1];
            short sampleVal = (short) ((high << 8) | low);
            samples[i] = sampleVal / 32768.0f; // normalize to [-1.0, 1.0]
        }
        return samples;
    }

    /**
     * Runs vocoder analysis on PCM samples and produces SongData.
     */
    public static SongData vocode(float[] samples, float sampleRate) {
        return vocode(samples, sampleRate, "female");
    }

    /**
     * Runs vocoder analysis on PCM samples with a specific voice variant and produces SongData.
     */
    public static SongData vocode(float[] samples, float sampleRate, String voice) {
        SongData songData = new SongData();
        songData.tempo = 1.0;

        int hopSize = (int) (sampleRate * 0.05); // 50 ms hop size (20 Hz)
        if (hopSize < 128) hopSize = 128;

        // Choose next power of 2 for FFT size (at least hopSize * 2 for overlap resolution)
        int fftSize = 1024;
        while (fftSize < hopSize * 2) {
            fftSize *= 2;
        }

        // 1. Initial pass: find the maximum magnitude peak in the file to calibrate volume range
        double maxMagInFile = 0.001;
        int totalFrames = samples.length / hopSize;
        
        for (int f = 0; f < totalFrames; f++) {
            int startSample = f * hopSize;
            if (startSample + hopSize > samples.length) break;

            // Center-aligned FFT copy
            int center = startSample + hopSize / 2;
            int fftStart = center - fftSize / 2;
            double[] re = new double[fftSize];
            for (int n = 0; n < fftSize; n++) {
                int idx = fftStart + n;
                if (idx >= 0 && idx < samples.length) {
                    re[n] = samples[idx];
                } else {
                    re[n] = 0.0;
                }
            }

            // Hann Window
            for (int n = 0; n < fftSize; n++) {
                double w = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * n / (fftSize - 1)));
                re[n] *= w;
            }

            double[] im = new double[fftSize];
            fft(re, im);

            for (int k = 0; k <= fftSize / 2; k++) {
                double mag = Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                if (mag > maxMagInFile) {
                    maxMagInFile = mag;
                }
            }
        }

        // Formant tracking slots initialized to average speech formants
        double f1 = 500.0;
        double f2 = 1500.0;
        double f3 = 2500.0;
        
        double prevRms = 0.0;

        // 2. Second pass: perform detailed frame classification and formant tracking
        for (int f = 0; f < totalFrames; f++) {
            int startSample = f * hopSize;
            if (startSample + hopSize > samples.length) break;

            // Compute time-domain features on the current hop (50ms)
            double sumSq = 0.0;
            double zcCount = 0.0;
            for (int n = 0; n < hopSize; n++) {
                int idx = startSample + n;
                float s = samples[idx];
                sumSq += s * s;

                if (n > 0) {
                    float sPrev = samples[idx - 1];
                    int sign1 = s >= 0 ? 1 : -1;
                    int sign2 = sPrev >= 0 ? 1 : -1;
                    if (sign1 != sign2) {
                        zcCount += 1.0;
                    }
                }
            }
            double rms = Math.sqrt(sumSq / hopSize);
            double zcr = zcCount / (double) (hopSize - 1);

            // Compute frequency-domain features via FFT
            int center = startSample + hopSize / 2;
            int fftStart = center - fftSize / 2;
            double[] re = new double[fftSize];
            for (int n = 0; n < fftSize; n++) {
                int idx = fftStart + n;
                if (idx >= 0 && idx < samples.length) {
                    re[n] = samples[idx];
                } else {
                    re[n] = 0.0;
                }
            }

            // Hann Window
            for (int n = 0; n < fftSize; n++) {
                double w = 0.5 * (1.0 - Math.cos(2.0 * Math.PI * n / (fftSize - 1)));
                re[n] *= w;
            }

            double[] im = new double[fftSize];
            fft(re, im);

            // Compute magnitude spectrum
            int halfSize = fftSize / 2;
            double[] magnitude = new double[halfSize + 1];
            double sumMag = 0.0;
            double sumLogMag = 0.0;
            double weightedCentroidSum = 0.0;
            
            for (int k = 0; k <= halfSize; k++) {
                magnitude[k] = Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                double freq = k * (sampleRate / (double) fftSize);
                
                sumMag += magnitude[k];
                sumLogMag += Math.log(magnitude[k] + 1e-10);
                weightedCentroidSum += freq * magnitude[k];
            }

            // Wiener entropy (Spectral Flatness)
            double arithmeticMean = sumMag / (double) (halfSize + 1);
            double geometricMean = Math.exp(sumLogMag / (double) (halfSize + 1));
            double spectralFlatness = arithmeticMean > 1e-10 ? geometricMean / arithmeticMean : 0.0;

            // Spectral Centroid
            double spectralCentroid = sumMag > 1e-10 ? weightedCentroidSum / sumMag : 0.0;

            // Frame classification
            boolean isSilence = rms < 0.006;
            
            // Unvoiced check based on high ZCR and Flatness (noise-like)
            boolean isUnvoiced = !isSilence && (zcr > 0.14 || (zcr > 0.08 && spectralFlatness > 0.18));

            if (isSilence) {
                // Decay tracking frequencies slightly towards default centers in silence
                f1 = f1 * 0.9 + 500.0 * 0.1;
                f2 = f2 * 0.9 + 1500.0 * 0.1;
                f3 = f3 * 0.9 + 2500.0 * 0.1;
                prevRms = rms;
                continue;
            }

            if (isUnvoiced) {
                // Check if this is a plosive burst (sudden onset transient)
                double rmsDelta = rms - prevRms;
                boolean isPlosive = rmsDelta > 0.015 && prevRms < 0.012;
                
                // Map volume
                double volDb = 20 * Math.log10(rms / (maxMagInFile + 1e-5));
                double volume = Math.max(0.1, Math.min(1.0, (volDb - (-35.0)) / 35.0));

                if (isPlosive) {
                    if (spectralCentroid < 1200.0) {
                        // /p/ (low frequency pop) - cherry wood button click
                        songData.notes.add(new SongNoteData("minecraft:block.cherry_wood_button.click_on", 1.0, volume * 1.0, f));
                    } else if (spectralCentroid < 3500.0) {
                        // /k/ (mid frequency tick) - note block hat
                        songData.notes.add(new SongNoteData("minecraft:block.note_block.hat", 1.0, volume * 0.9, f));
                    } else {
                        // /t/ (high frequency click/snap) - note block snare
                        songData.notes.add(new SongNoteData("minecraft:block.note_block.snare", 1.0, volume * 0.8, f));
                    }
                } else {
                    if (rms < 0.015) {
                        // /f/ or /th/ (quiet weak fricative) - amethyst shimmer
                        songData.notes.add(new SongNoteData("minecraft:block.amethyst_block.chime", 1.0, volume * 0.5, f));
                    } else if (spectralCentroid > 6500.0) {
                        // /s/ (high sibilant) - tnt fuse
                        songData.notes.add(new SongNoteData("minecraft:entity.tnt.primed", 1.0, volume * 0.8, f));
                    } else {
                        // /sh/ (mid sibilant) - tnt fuse pitched down
                        songData.notes.add(new SongNoteData("minecraft:entity.tnt.primed", 0.6, volume * 0.7, f));
                    }
                }
            } else {
                // VOICED frame: Extract peaks (formants)
                List<Peak> peaks = new ArrayList<>();
                for (int k = 1; k < halfSize; k++) {
                    if (magnitude[k] > magnitude[k - 1] && magnitude[k] > magnitude[k + 1]) {
                        double freq = k * (sampleRate / (double) fftSize);
                        // Restrict peak detection to valid voice formant boundaries
                        if (freq > 80.0 && freq < 5000.0) {
                            peaks.add(new Peak(freq, magnitude[k]));
                        }
                    }
                }

                // Sort peaks by magnitude descending
                peaks.sort((p1, p2) -> Double.compare(p2.magnitude, p1.magnitude));

                // Grab top candidates (up to 8)
                List<Peak> candidates = new ArrayList<>();
                for (int i = 0; i < Math.min(8, peaks.size()); i++) {
                    candidates.add(peaks.get(i));
                }

                // Ensure we have at least 3 dummy candidates for tracking slots
                while (candidates.size() < 3) {
                    candidates.add(new Peak(1000.0, 1e-5));
                }

                // Track F1, F2, F3 via Nearest Neighbor
                Peak f1Peak = popNearestCandidate(candidates, f1);
                Peak f2Peak = popNearestCandidate(candidates, f2);
                Peak f3Peak = popNearestCandidate(candidates, f3);

                f1 = f1Peak.frequency;
                f2 = f2Peak.frequency;
                f3 = f3Peak.frequency;

                // Add F1, F2, F3 notes
                addVoicedPeakNote(songData, f1, f1Peak.magnitude, maxMagInFile, f, voice);
                addVoicedPeakNote(songData, f2, f2Peak.magnitude, maxMagInFile, f, voice);
                addVoicedPeakNote(songData, f3, f3Peak.magnitude, maxMagInFile, f, voice);

                // Add up to 3 remaining high energy harmonics for vocal density
                int extraCount = 0;
                for (Peak extra : candidates) {
                    if (extra.magnitude > maxMagInFile * 0.05 && extraCount < 3) {
                        addVoicedPeakNote(songData, extra.frequency, extra.magnitude, maxMagInFile, f, voice);
                        extraCount++;
                    }
                }
            }

            prevRms = rms;
        }

        return songData;
    }

    private static Peak popNearestCandidate(List<Peak> candidates, double targetFreq) {
        int bestIdx = 0;
        double minDiff = Double.MAX_VALUE;
        for (int i = 0; i < candidates.size(); i++) {
            double diff = Math.abs(candidates.get(i).frequency - targetFreq);
            if (diff < minDiff) {
                minDiff = diff;
                bestIdx = i;
            }
        }
        return candidates.remove(bestIdx);
    }

    private static void addVoicedPeakNote(SongData songData, double freq, double magnitude, double maxMagInFile, int tick, String voice) {
        // Convert Hz to MIDI Note Number
        double midiFloat = 69.0 + 12.0 * Math.log(freq / 440.0) / Math.log(2.0);
        
        if ("male".equalsIgnoreCase(voice)) {
            midiFloat -= 8.0; // Shift down by 8 semitones for male voice depth
        }
        
        int midi = (int) Math.round(midiFloat);
        if (midi < 30) midi = 30;
        if (midi > 102) midi = 102;

        // Choose the best instrument mapped to the note range
        InstrumentMapping bestInst = null;
        double minDistance = Double.MAX_VALUE;

        // Find instruments enclosing this note
        List<InstrumentMapping> candidates = new ArrayList<>();
        for (InstrumentMapping inst : INSTRUMENTS) {
            if (midi >= inst.minMidi && midi <= inst.maxMidi) {
                candidates.add(inst);
            }
        }

        if (!candidates.isEmpty()) {
            // Pick the one whose center is closest to our MIDI note
            for (InstrumentMapping inst : candidates) {
                double dist = Math.abs(midi - inst.centerMidi);
                if (dist < minDistance) {
                    minDistance = dist;
                    bestInst = inst;
                }
            }
        } else {
            // Find closest instrument overall
            for (InstrumentMapping inst : INSTRUMENTS) {
                double dist;
                if (midi < inst.minMidi) dist = inst.minMidi - midi;
                else dist = midi - inst.maxMidi;

                if (dist < minDistance) {
                    minDistance = dist;
                    bestInst = inst;
                }
            }
            // Clamp note to the closest instrument range
            if (midi < bestInst.minMidi) midi = bestInst.minMidi;
            if (midi > bestInst.maxMidi) midi = bestInst.maxMidi;
        }

        // Calculate pitch multiplier (0.5 to 2.0 relative to instrument's center octave)
        double pitch = Math.pow(2.0, (midi - bestInst.centerMidi) / 12.0);

        // Convert magnitude to relative volume (dB scale)
        double db = 20 * Math.log10(magnitude / (maxMagInFile + 1e-8));
        // Map -30dB..0dB range to 0.1..1.0 volume multiplier
        double volume = Math.max(0.1, Math.min(1.0, (db - (-30.0)) / 30.0));

        songData.notes.add(new SongNoteData(bestInst.name, pitch, volume, tick));
    }

    /**
     * Standard in-place Radix-2 Cooley-Tukey DIT FFT.
     */
    private static void fft(double[] re, double[] im) {
        int n = re.length;
        // Bit reversal
        int j = 0;
        for (int i = 0; i < n; i++) {
            if (i < j) {
                double tempRe = re[i];
                re[i] = re[j];
                re[j] = tempRe;
                double tempIm = im[i];
                im[i] = im[j];
                im[j] = tempIm;
            }
            int m = n >> 1;
            while (m >= 1 && j >= m) {
                j -= m;
                m >>= 1;
            }
            j += m;
        }

        // Cooley-Tukey butterfly computations
        for (int len = 2; len <= n; len <<= 1) {
            double angle = -2.0 * Math.PI / len;
            double wlenRe = Math.cos(angle);
            double wlenIm = Math.sin(angle);
            for (int i = 0; i < n; i += len) {
                double wRe = 1.0;
                double wIm = 0.0;
                for (int k = 0; k < len / 2; k++) {
                    int u = i + k;
                    int v = i + k + len / 2;
                    double tReVal = re[v] * wRe - im[v] * wIm;
                    double tImVal = re[v] * wIm + im[v] * wRe;
                    re[v] = re[u] - tReVal;
                    im[v] = im[u] - tImVal;
                    re[u] += tReVal;
                    im[u] += tImVal;

                    double nextWRe = wRe * wlenRe - wIm * wlenIm;
                    double nextWIm = wRe * wlenIm + wIm * wlenRe;
                    wRe = nextWRe;
                    wIm = nextWIm;
                }
            }
        }
    }
}
