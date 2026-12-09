package com.brouken.player.audio;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.os.Build;

import java.util.List;

/** Which kinds of audio outputs are connected. */
public final class AudioRoutes {

    private AudioRoutes() {
    }

    /**
     * Whether movie audio currently plays through the device's own speakers (not headphones, HDMI,
     * Bluetooth, USB...). From API 33 the actual route of media audio; before, an estimate from the
     * connected outputs.
     */
    public static boolean isBuiltInSpeakerRoute(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
            if (audioManager != null) {
                final AudioAttributes attributes = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build();
                List<AudioDeviceInfo> devices = null;
                try {
                    devices = audioManager.getAudioDevicesForAttributes(attributes);
                } catch (RuntimeException ignored) {
                    // Fall back to the estimate below
                }
                if (devices != null && !devices.isEmpty()) {
                    for (AudioDeviceInfo device : devices) {
                        final int type = device.getType();
                        if (type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                                && type != AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE) {
                            return false;
                        }
                    }
                    return true;
                }
            }
        }
        return !hasHeadphones(context) && !hasExternalOutput(context);
    }

    /** Whether headphones (wired, USB or Bluetooth) are connected: media audio goes to them. */
    public static boolean hasHeadphones(Context context) {
        for (AudioDeviceInfo device : getOutputs(context)) {
            if (isHeadphones(device.getType())) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether an output that may play multichannel audio itself is connected (TV, AV receiver,
     * soundbar): virtual surround would replace its surround sound with a stereo mix.
     */
    public static boolean hasExternalOutput(Context context) {
        for (AudioDeviceInfo device : getOutputs(context)) {
            switch (device.getType()) {
                case AudioDeviceInfo.TYPE_HDMI:
                case AudioDeviceInfo.TYPE_HDMI_ARC:
                case AudioDeviceInfo.TYPE_HDMI_EARC:
                case AudioDeviceInfo.TYPE_LINE_ANALOG:
                case AudioDeviceInfo.TYPE_LINE_DIGITAL:
                case AudioDeviceInfo.TYPE_AUX_LINE:
                case AudioDeviceInfo.TYPE_DOCK:
                    return true;
                default:
                    break;
            }
        }
        return false;
    }

    private static boolean isHeadphones(int type) {
        switch (type) {
            case AudioDeviceInfo.TYPE_WIRED_HEADSET:
            case AudioDeviceInfo.TYPE_WIRED_HEADPHONES:
            case AudioDeviceInfo.TYPE_BLUETOOTH_A2DP:
            case AudioDeviceInfo.TYPE_USB_HEADSET:
            // USB-C earphones and DAC dongles often report themselves as generic USB audio devices
            case AudioDeviceInfo.TYPE_USB_DEVICE:
            case AudioDeviceInfo.TYPE_HEARING_AID:
            case AudioDeviceInfo.TYPE_BLE_HEADSET:
            case AudioDeviceInfo.TYPE_BLE_BROADCAST:
                return true;
            default:
                return false;
        }
    }

    private static AudioDeviceInfo[] getOutputs(Context context) {
        final AudioManager audioManager = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        if (audioManager == null) {
            return new AudioDeviceInfo[0];
        }
        return audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS);
    }
}
