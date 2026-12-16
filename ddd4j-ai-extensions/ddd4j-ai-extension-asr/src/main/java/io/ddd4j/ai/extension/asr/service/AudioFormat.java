package io.ddd4j.ai.extension.asr.service;

import java.beans.ConstructorProperties;

import java.util.Objects;

/**
 * 音频格式描述（转写前的重采样输入）。
 *
 * @author ddd4j
 */

public final class AudioFormat {

    private static final long serialVersionUID = 0L;

    private final int sampleRate;

    private final int channels;

    private final int bitsPerSample;

    private final boolean signed;

    /**
     * 常见 44.1kHz 立体声 16-bit WAV 格式。
     *
     * @return 44100Hz、2 声道、16 位有符号 PCM 的格式描述
     */
    public static AudioFormat wav44100Stereo16() {
        return new AudioFormat(44_100, 2, 16, true);
    }

    /**
     * 指定裸 PCM 输入的采样格式。WAV 文件优先使用文件头中的参数。
     *
     * @param sampleRate 采样率（Hz）
     * @param channels 声道数
     * @param bitsPerSample 位深（8/16/24）
     * @param signed 是否为有符号 PCM
     */
    @ConstructorProperties({ "sampleRate", "channels", "bitsPerSample", "signed" })
    public AudioFormat(int sampleRate, int channels, int bitsPerSample, boolean signed) {
        this.sampleRate = sampleRate;
        this.channels = channels;
        this.bitsPerSample = bitsPerSample;
        this.signed = signed;
    }

    /**
     * 获取每秒采样次数。
     *
     * @return 采样率，单位为 Hz
     */
    public int sampleRate() {
        return sampleRate;
    }

    /**
     * 获取并行声道数量。
     *
     * @return 声道数
     */
    public int channels() {
        return channels;
    }

    /**
     * 获取单个声道每次采样的位深。
     *
     * @return 采样位数
     */
    public int bitsPerSample() {
        return bitsPerSample;
    }

    /**
     * 获取 PCM 采样的符号约定。
     *
     * @return 有符号时为 true
     */
    public boolean signed() {
        return signed;
    }

    /**
     * 获取每秒采样次数。
     *
     * @return 采样率，单位为 Hz
     */
    public int getSampleRate() {
        return sampleRate();
    }

    /**
     * 获取并行声道数量。
     *
     * @return 声道数
     */
    public int getChannels() {
        return channels();
    }

    /**
     * 获取单个声道每次采样的位深。
     *
     * @return 采样位数
     */
    public int getBitsPerSample() {
        return bitsPerSample();
    }

    /**
     * 获取 PCM 采样的符号约定。
     *
     * @return 有符号时为 true
     */
    public boolean getSigned() {
        return signed();
    }

    @Override
    public boolean equals(Object obj) {
        if (this == obj) {
            return true;
        }
        if (Objects.isNull(obj) || getClass() != obj.getClass()) {
            return false;
        }
        AudioFormat other = (AudioFormat) obj;
        return this.sampleRate == other.sampleRate && this.channels == other.channels && this.bitsPerSample == other.bitsPerSample && this.signed == other.signed;
    }

    @Override
    public int hashCode() {
        int result = 0;
        result = 31 * result + Integer.hashCode(sampleRate);
        result = 31 * result + Integer.hashCode(channels);
        result = 31 * result + Integer.hashCode(bitsPerSample);
        result = 31 * result + Boolean.hashCode(signed);
        return result;
    }

    @Override
    public String toString() {
        return "AudioFormat[sampleRate=" + sampleRate + ", channels=" + channels + ", bitsPerSample=" + bitsPerSample + ", signed=" + signed + "]";
    }
}
