package com.eterna.literec.core.config;

public enum EncoderType {
    AUTO("Auto (GPU First)", "auto", "AUTO", false),
    NVENC("NVIDIA NVENC (h264_nvenc)", "h264_nvenc", "NVENC", true),
    AMF("AMD AMF (h264_amf)", "h264_amf", "AMF", true),
    QSV("Intel QuickSync (h264_qsv)", "h264_qsv", "QSV", true),
    MF("Windows GPU (h264_mf)", "h264_mf", "MF-GPU", true),
    VAAPI("Linux GPU (h264_vaapi)", "h264_vaapi", "VAAPI", true),
    VIDEOTOOLBOX("Apple GPU (h264_videotoolbox)", "h264_videotoolbox", "VT-GPU", true),
    CPU_X264("CPU Ultrafast (libx264)", "libx264", "CPU", false);

    public final String displayName;
    public final String ffmpegCodec;
    public final String shortLabel;
    public final boolean hardware;

    EncoderType(String displayName, String ffmpegCodec, String shortLabel, boolean hardware) {
        this.displayName = displayName;
        this.ffmpegCodec = ffmpegCodec;
        this.shortLabel = shortLabel;
        this.hardware = hardware;
    }

    public boolean isHardware() {
        return this.hardware;
    }

    public EncoderType next() {
        EncoderType[] all = values();
        return all[(this.ordinal() + 1) % all.length];
    }
}
