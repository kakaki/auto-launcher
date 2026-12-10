package pl.kakaki.autolauncher;

import android.Manifest;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Locale;

/**
 * Głos do Home Assistant: rozpoznanie mowy (usługa Androida, np. Google), wysłanie tekstu do Assist
 * (/api/conversation/process) i odczytanie odpowiedzi syntezą mowy. Bez mikrofonu można wpisać komendę.
 */
class Assist {
    interface Host {
        /** pokaż odpowiedź na ekranie (baner) */
        void assistReply(String command, String reply, boolean error);
    }

    static final int REQ_MIC = 301;
    private final MainActivity act;
    private final HaPanel ha;
    private final Host host;
    private SpeechRecognizer sr;
    private TextToSpeech tts;
    private boolean ttsReady;
    private AlertDialog dlg;
    private TextView status, heard;
    private ImageView mic;

    Assist(MainActivity act, HaPanel ha, Host host) {
        this.act = act;
        this.ha = ha;
        this.host = host;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, act.getResources().getDisplayMetrics());
    }

    /** Start z przycisku mikrofonu. */
    void start() {
        if (!ha.configured()) {
            android.widget.Toast.makeText(act, R.string.weather_need_ha, android.widget.Toast.LENGTH_LONG).show();
            return;
        }
        if (tts == null) tts = new TextToSpeech(act, st -> ttsReady = st == TextToSpeech.SUCCESS);
        showDialog();
        if (!SpeechRecognizer.isRecognitionAvailable(act)) {
            status.setText(R.string.assist_no_speech);
            return;
        }
        if (act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            status.setText(R.string.assist_need_mic);
            act.requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC);
            return;
        }
        listen();
    }

    /** Wynik pytania o mikrofon (z onRequestPermissionsResult). */
    void onPermission(boolean granted) {
        if (dlg == null || !dlg.isShowing()) return;
        if (granted) listen();
        else status.setText(R.string.assist_mic_denied);
    }

    private void showDialog() {
        LinearLayout box = new LinearLayout(act);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.setPadding(dp(24), dp(16), dp(24), dp(8));
        mic = new ImageView(act);
        mic.setImageResource(R.drawable.ic_mic);
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(Color.WHITE));
        mic.setPadding(dp(22), dp(22), dp(22), dp(22));
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(0xFF18BCF2);
        mic.setBackground(g);
        mic.setOnClickListener(v -> {
            if (SpeechRecognizer.isRecognitionAvailable(act)
                    && act.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) listen();
        });
        box.addView(mic, new LinearLayout.LayoutParams(dp(110), dp(110)));
        status = new TextView(act);
        status.setTextColor(0xCCFFFFFF);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(14), 0, 0);
        box.addView(status);
        heard = new TextView(act);
        heard.setTextColor(Color.WHITE);
        heard.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        heard.setGravity(Gravity.CENTER);
        heard.setPadding(0, dp(8), 0, dp(8));
        box.addView(heard);
        EditText typed = new EditText(act);
        typed.setSingleLine(true);
        typed.setHint(R.string.assist_type);
        typed.setImeOptions(EditorInfo.IME_ACTION_SEND);
        typed.setOnEditorActionListener((v, id, e) -> {
            String t = typed.getText().toString().trim();
            if (!t.isEmpty()) send(t);
            return true;
        });
        box.addView(typed, new LinearLayout.LayoutParams(dp(520), LinearLayout.LayoutParams.WRAP_CONTENT));
        TextView hint = new TextView(act);
        hint.setText(R.string.assist_hint);
        hint.setTextColor(0x80FFFFFF);
        hint.setPadding(0, dp(6), 0, 0);
        box.addView(hint);
        dlg = new AlertDialog.Builder(act, android.R.style.Theme_DeviceDefault_Dialog_Alert)
                .setTitle(R.string.assist)
                .setView(box)
                .setNegativeButton(R.string.close, null)
                .show();
        dlg.setOnDismissListener(d -> stopListening());
    }

    private void listen() {
        stopListening();
        sr = SpeechRecognizer.createSpeechRecognizer(act);
        sr.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) {
                status.setText(R.string.assist_listening);
                mic.setAlpha(1f);
            }
            public void onBeginningOfSpeech() { }
            public void onRmsChanged(float rms) {
                float s = 1f + Math.max(0, Math.min(rms, 10)) / 40f;
                mic.setScaleX(s);
                mic.setScaleY(s);
            }
            public void onBufferReceived(byte[] b) { }
            public void onEndOfSpeech() {
                status.setText(R.string.assist_thinking);
                mic.setScaleX(1f);
                mic.setScaleY(1f);
            }
            public void onError(int e) {
                mic.setScaleX(1f);
                mic.setScaleY(1f);
                status.setText(e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        ? R.string.assist_not_heard : R.string.assist_error_speech);
            }
            public void onResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r == null || r.isEmpty()) {
                    status.setText(R.string.assist_not_heard);
                    return;
                }
                send(r.get(0));
            }
            public void onPartialResults(Bundle b) {
                ArrayList<String> r = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (r != null && !r.isEmpty()) heard.setText(r.get(0));
            }
            public void onEvent(int t, Bundle b) { }
        });
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault().toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        status.setText(R.string.assist_listening);
        heard.setText("");
        sr.startListening(i);
    }

    private void stopListening() {
        if (sr != null) {
            try {
                sr.destroy();
            } catch (Exception ignored) {
            }
            sr = null;
        }
    }

    private void send(String text) {
        stopListening();
        heard.setText("„" + text + "”");
        status.setText(R.string.assist_thinking);
        ha.converse(text, r -> {
            boolean err = r[1] != null;
            String reply = err ? r[1] : (r[0] == null || r[0].isEmpty() ? act.getString(R.string.sent) : r[0]);
            if (dlg != null) dlg.dismiss();
            host.assistReply(text, reply, err);
            if (!err) speak(reply);
        });
    }

    private void speak(String text) {
        if (tts == null || !ttsReady || text == null || text.isEmpty()) return;
        tts.setLanguage(Locale.getDefault());
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "assist");
    }

    void destroy() {
        stopListening();
        if (tts != null) tts.shutdown();
    }
}
