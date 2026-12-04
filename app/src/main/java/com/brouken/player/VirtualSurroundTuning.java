package com.brouken.player;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

import com.brouken.player.audio.RoomModel;
import com.brouken.player.audio.RoomParams;

/**
 * Live tuning of the headphone virtual surround (virtual room), from the player: effect on / off,
 * every value of the room and the dialogue, heard a moment after each change and saved in the
 * preferences; a button restores the defaults. Not used with a profile built into the app, which
 * is played as measured.
 */
final class VirtualSurroundTuning {

    interface Listener {
        void onRoomChanged(RoomModel room);

        void onDialogueChanged(int decibels);

        void onEffectToggled(boolean on);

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

    private RoomParams params;
    private boolean applyPending;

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
        params = prefs.virtualSurroundCustom;
    }

    static AlertDialog show(Activity activity, Prefs prefs, boolean effectOn, Listener listener) {
        return new VirtualSurroundTuning(activity, prefs, listener).show(effectOn);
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

        addRoomSliders(layout);

        // Dialogue boost (also in the settings)
        final TextView dialogueLabel = label(layout);
        final SeekBar dialogue = new SeekBar(activity);
        dialogue.setMax(DIALOGUE_LEVELS.length - 1);
        final int dialogueIndex = dialogueIndex(prefs.virtualSurroundDialogue);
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

        final Button reset = new Button(activity);
        reset.setText(R.string.virtual_surround_tuning_reset);
        reset.setOnClickListener(v -> {
            prefs.resetVirtualSurround();
            params = prefs.virtualSurroundCustom;
            updateSliders();
            dialogue.setProgress(dialogueIndex(prefs.virtualSurroundDialogue));
            listener.onDialogueChanged(prefs.virtualSurroundDialogue);
            handler.removeCallbacks(apply);
            apply();
        });
        final LinearLayout.LayoutParams resetParams = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        resetParams.topMargin = Utils.dpToPx(16);
        layout.addView(reset, resetParams);

        final ScrollView scrollView = new ScrollView(activity);
        scrollView.addView(layout);
        final AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(R.string.virtual_surround_tuning_title)
                .setView(scrollView)
                .setPositiveButton(R.string.virtual_surround_tuning_close, null)
                .create();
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

    private void addRoomSliders(LinearLayout layout) {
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
    }

    /** A value of the virtual room was changed by the user. */
    private void onUserChange() {
        handler.removeCallbacks(apply);
        handler.postDelayed(apply, APPLY_DELAY_MS);
        applyPending = true;
    }

    private void apply() {
        applyPending = false;
        prefs.updateVirtualSurroundCustom(params);
        listener.onRoomChanged(params);
    }

    private static int dialogueIndex(int decibels) {
        for (int i = 0; i < DIALOGUE_LEVELS.length; i++) {
            if (DIALOGUE_LEVELS[i] == decibels) {
                return i;
            }
        }
        return 0;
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
        }

        private double value(int progress) {
            return min + progress * step;
        }

        void set(double value) {
            final int progress = (int) Math.round((value - min) / step);
            seekBar.setProgress(progress);
            label.setText(format.format(value(progress)));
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
