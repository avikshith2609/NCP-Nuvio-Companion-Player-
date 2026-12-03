package com.brouken.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Spinner;
import android.widget.Switch;
import android.widget.TextView;

import com.brouken.player.audio.RoomModel;
import com.brouken.player.audio.RoomParams;
import com.brouken.player.audio.RoomPreset;

import java.util.ArrayList;
import java.util.List;

/**
 * Live tuning of the headphone virtual surround, from the player: room (presets, the custom
 * room, imported HeSuVi files), then every value of the room, heard a moment after each change.
 * Moving a slider makes the tuned room the custom room ({@link RoomPreset#CUSTOM}), saved in the
 * preferences. The room values do not apply to imported files (measured responses).
 */
final class VirtualSurroundTuning {

    interface Listener {
        void onRoomChanged(RoomModel room);

        void onDialogueChanged(int decibels);

        void onEffectToggled(boolean on);

        /** The user wants to import a HeSuVi file (the dialog is closed). */
        void onImportRequested();

        void onClosed();
    }

    /** Waiting time after a slider move before rebuilding the room (it takes a moment). */
    private static final long APPLY_DELAY_MS = 350;
    private static final int[] DIALOGUE_LEVELS = {0, 3, 6};

    private final Activity activity;
    private final Prefs prefs;
    private final Listener listener;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable apply = this::apply;
    /** Room keys of the spinner entries (presets, then imported files) and their labels. */
    private final List<String> keys = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();

    private String roomKey;
    private RoomParams params;
    private Spinner roomSpinner;
    private TextView fileHint;
    private boolean applyPending;
    private final List<Slider> sliders = new ArrayList<>();

    private Slider distance;
    private Slider size;
    private Slider reverb;
    private Slider level;
    private Slider width;
    private Slider brightness;
    private Slider height;

    private VirtualSurroundTuning(Activity activity, Prefs prefs, Listener listener) {
        this.activity = activity;
        this.prefs = prefs;
        this.listener = listener;
        final CharSequence[] presetLabels = activity.getResources().getTextArray(R.array.virtual_surround_room_entries);
        final RoomPreset[] presets = RoomPreset.values();
        for (int i = 0; i < presets.length; i++) {
            keys.add(presets[i].key);
            labels.add(presetLabels[i].toString());
        }
        for (String name : Prefs.getHesuviNames(activity)) {
            keys.add(Prefs.ROOM_FILE_PREFIX + name);
            labels.add(activity.getString(R.string.virtual_surround_room_file, name));
        }
        roomKey = keys.contains(prefs.virtualSurroundRoom) ? prefs.virtualSurroundRoom : RoomPreset.LISTENING_ROOM.key;
        params = isFile(roomKey) ? prefs.virtualSurroundCustom : RoomPreset.fromKey(roomKey).resolve(prefs.virtualSurroundCustom);
    }

    static AlertDialog show(Activity activity, Prefs prefs, boolean effectOn, Listener listener) {
        return new VirtualSurroundTuning(activity, prefs, listener).show(effectOn);
    }

    private static boolean isFile(String key) {
        return key.startsWith(Prefs.ROOM_FILE_PREFIX);
    }

    private AlertDialog show(boolean effectOn) {
        final LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        final int padding = Utils.dpToPx(20);
        layout.setPadding(padding, Utils.dpToPx(8), padding, Utils.dpToPx(8));

        final TextView hint = new TextView(activity);
        hint.setText(R.string.virtual_surround_tuning_hint);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        hint.setAlpha(0.8f);
        layout.addView(hint);

        final Switch effect = new Switch(activity);
        effect.setText(R.string.virtual_surround_tuning_effect);
        effect.setChecked(effectOn);
        effect.setPadding(0, Utils.dpToPx(12), 0, Utils.dpToPx(4));
        effect.setOnCheckedChangeListener((button, checked) -> listener.onEffectToggled(checked));
        layout.addView(effect);

        final TextView roomLabel = label(layout);
        roomLabel.setText(R.string.virtual_surround_tuning_room);
        roomSpinner = new Spinner(activity);
        final ArrayAdapter<String> adapter = new ArrayAdapter<>(activity, android.R.layout.simple_spinner_item, labels);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        roomSpinner.setAdapter(adapter);
        roomSpinner.setSelection(keys.indexOf(roomKey));
        roomSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                final String key = keys.get(position);
                if (key.equals(roomKey)) {
                    return;
                }
                roomKey = key;
                if (!isFile(key)) {
                    params = RoomPreset.fromKey(key).resolve(prefs.virtualSurroundCustom);
                    updateSliders();
                }
                updateEnabled();
                handler.removeCallbacks(apply);
                apply();
            }

            @Override
            public void onNothingSelected(AdapterView<?> parent) {
            }
        });
        layout.addView(roomSpinner);

        final Button importButton = new Button(activity);
        importButton.setText(R.string.virtual_surround_tuning_import);
        layout.addView(importButton, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        fileHint = new TextView(activity);
        fileHint.setText(R.string.virtual_surround_tuning_file_hint);
        fileHint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        fileHint.setAlpha(0.8f);
        layout.addView(fileHint);

        distance = new Slider(layout, RoomParams.MIN_DISTANCE, RoomParams.MAX_DISTANCE, 0.1,
                v -> activity.getString(R.string.virtual_surround_tuning_distance, v),
                v -> params = params.withDistance(v));
        size = new Slider(layout, RoomParams.MIN_SIZE, RoomParams.MAX_SIZE, 0.05,
                v -> activity.getString(R.string.virtual_surround_tuning_size, params.withSize(v).describeSize()),
                v -> params = params.withSize(v));
        reverb = new Slider(layout, RoomParams.MIN_REVERB, RoomParams.MAX_REVERB, 0.01,
                v -> activity.getString(R.string.virtual_surround_tuning_reverb, v),
                v -> params = params.withReverbTime(v));
        level = new Slider(layout, RoomParams.MIN_ROOM_LEVEL, RoomParams.MAX_ROOM_LEVEL, 0.5,
                v -> activity.getString(R.string.virtual_surround_tuning_level, v),
                v -> params = params.withRoomLevel(v));
        width = new Slider(layout, RoomParams.MIN_FRONT_WIDTH, RoomParams.MAX_FRONT_WIDTH, 1,
                v -> activity.getString(R.string.virtual_surround_tuning_width, v),
                v -> params = params.withFrontWidth(v));
        brightness = new Slider(layout, RoomParams.MIN_BRIGHTNESS, RoomParams.MAX_BRIGHTNESS, 0.5,
                v -> activity.getString(R.string.virtual_surround_tuning_brightness, v),
                v -> params = params.withBrightness(v));
        final double[] heights = RoomParams.SCREEN_HEIGHTS;
        height = new Slider(layout, heights[0], heights[heights.length - 1], heights[1] - heights[0],
                v -> activity.getString(R.string.virtual_surround_tuning_height, v),
                v -> params = params.withScreenHeight(v));
        updateSliders();
        updateEnabled();

        // Dialogue boost (also in the settings), for synthesised rooms and files
        final TextView dialogueLabel = label(layout);
        final SeekBar dialogue = new SeekBar(activity);
        dialogue.setMax(DIALOGUE_LEVELS.length - 1);
        int dialogueIndex = 0;
        for (int i = 0; i < DIALOGUE_LEVELS.length; i++) {
            if (DIALOGUE_LEVELS[i] == prefs.virtualSurroundDialogue) {
                dialogueIndex = i;
            }
        }
        dialogue.setProgress(dialogueIndex);
        dialogueLabel.setText(activity.getString(R.string.virtual_surround_tuning_dialogue, DIALOGUE_LEVELS[dialogueIndex]));
        dialogue.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
            @Override
            public void onProgressChanged(SeekBar seekBar, int progress, boolean fromUser) {
                final int decibels = DIALOGUE_LEVELS[progress];
                dialogueLabel.setText(activity.getString(R.string.virtual_surround_tuning_dialogue, decibels));
                if (fromUser) {
                    prefs.updateVirtualSurroundDialogue(decibels);
                    listener.onDialogueChanged(decibels);
                }
            }
        });
        layout.addView(dialogue);

        final ScrollView scrollView = new ScrollView(activity);
        scrollView.addView(layout);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.virtual_surround_tuning_title)
                .setView(scrollView)
                .setPositiveButton(R.string.virtual_surround_tuning_close, null)
                .create();
        importButton.setOnClickListener(v -> {
            dialog.dismiss();
            listener.onImportRequested();
        });
        dialog.setOnDismissListener(d -> {
            // Do not lose the last change
            if (applyPending) {
                handler.removeCallbacks(apply);
                apply();
            }
            listener.onClosed();
        });
        dialog.show();
        return dialog;
    }

    /** A value of the room was changed by the user: the tuned room becomes the custom room. */
    private void onUserChange() {
        if (!RoomPreset.CUSTOM.key.equals(roomKey)) {
            roomKey = RoomPreset.CUSTOM.key;
            roomSpinner.setSelection(keys.indexOf(roomKey));
        }
        handler.removeCallbacks(apply);
        handler.postDelayed(apply, APPLY_DELAY_MS);
        applyPending = true;
    }

    private void apply() {
        applyPending = false;
        if (RoomPreset.CUSTOM.key.equals(roomKey)) {
            prefs.updateVirtualSurroundCustom(params);
        }
        prefs.updateVirtualSurroundRoom(roomKey);
        listener.onRoomChanged(prefs.getVirtualSurroundRoomModel());
    }

    private void updateSliders() {
        distance.set(params.distance);
        size.set(params.size);
        reverb.set(params.reverbTime);
        level.set(params.roomLevelDb);
        width.set(params.frontWidth);
        brightness.set(params.brightnessDb);
        height.set(params.screenHeight);
    }

    /** The room values do not apply to a measured file. */
    private void updateEnabled() {
        final boolean file = isFile(roomKey);
        fileHint.setVisibility(file ? View.VISIBLE : View.GONE);
        for (Slider slider : sliders) {
            slider.setEnabled(!file);
        }
    }

    private TextView label(LinearLayout layout) {
        final TextView label = new TextView(activity);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        label.setPadding(0, Utils.dpToPx(12), 0, 0);
        layout.addView(label, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return label;
    }

    private interface Format {
        String format(double value);
    }

    private interface Change {
        void change(double value);
    }

    /** Label and seek bar for one value. */
    private final class Slider {
        private final double min;
        private final double step;
        private final SeekBar seekBar;
        private final TextView label;
        private final Format format;

        Slider(LinearLayout layout, double min, double max, double step, Format format, Change change) {
            this.min = min;
            this.step = step;
            this.format = format;
            label = label(layout);
            seekBar = new SeekBar(activity);
            seekBar.setMax((int) Math.round((max - min) / step));
            seekBar.setOnSeekBarChangeListener(new SimpleSeekBarListener() {
                @Override
                public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                    final double value = value(progress);
                    if (fromUser) {
                        change.change(value);
                        onUserChange();
                    }
                    label.setText(format.format(value));
                }
            });
            layout.addView(seekBar);
            sliders.add(this);
        }

        private double value(int progress) {
            return min + progress * step;
        }

        void set(double value) {
            final int progress = (int) Math.round((value - min) / step);
            seekBar.setProgress(progress);
            label.setText(format.format(value(progress)));
        }

        void setEnabled(boolean enabled) {
            seekBar.setEnabled(enabled);
            label.setAlpha(enabled ? 1f : 0.4f);
            seekBar.setAlpha(enabled ? 1f : 0.4f);
        }
    }

    private abstract static class SimpleSeekBarListener implements SeekBar.OnSeekBarChangeListener {
        @Override
        public void onStartTrackingTouch(SeekBar seekBar) {
        }

        @Override
        public void onStopTrackingTouch(SeekBar seekBar) {
        }
    }
}
