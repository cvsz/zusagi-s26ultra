package dev.zeaz.ultimate;

import android.app.Activity;
import android.os.Bundle;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.speech.RecognizerIntent;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.text.InputType;
import android.view.Gravity;
import android.view.WindowInsets;
import android.os.Build;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import org.json.JSONObject;
import java.net.HttpURLConnection;
import java.net.URL;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;

public final class MainActivity extends Activity {
    private static final int VOICE_REQUEST = 42;
    private static final int BACKGROUND = Color.rgb(10, 15, 27);
    private static final int PANEL = Color.rgb(24, 33, 52);
    private static final int TEXT = Color.rgb(239, 244, 255);
    private static final int SUBTLE = Color.rgb(155, 172, 196);
    private static final int ACCENT = Color.rgb(111, 128, 255);
    private static final int SUCCESS = Color.rgb(79, 215, 168);
    private EditText endpoint, token, input;
    private TextView status, output;
    private TextView speechStatus;
    private Button send, speak, intelligence, workforce;
    private Button openRenderer;
    private TextToSpeech tts;
    private SpeechAudioFocusController speechFocus;
    private JarvisHudView hud;
    private boolean busy = false;
    private boolean speechReady = false;
    private boolean destroyed = false;
    private boolean ttsInitialized = false;
    private boolean speechActive = false;
    private volatile HttpURLConnection activeChatConnection;
    private int requestGeneration = 0;
    private long utteranceGeneration = 0;
    private String activeUtteranceId;
    private final AssistantStateMachine assistantState = new AssistantStateMachine();
    private final WorkflowSequenceModel workflow = new WorkflowSequenceModel();
    private LinearLayout workflowCards;
    private EditText workflowTitle, workflowDependencies;
    private int workflowSequence = 0;

    @Override public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        speechFocus = new SpeechAudioFocusController(
                new AndroidSpeechAudioFocusPort(this), this::handleSpeechFocusLoss);
        tts = new TextToSpeech(this, result -> runOnUiThread(() -> {
            ttsInitialized = result == TextToSpeech.SUCCESS;
            if (!destroyed && ttsInitialized && tts != null) {
                speechReady = tts.setLanguage(new Locale("th", "TH")) >= TextToSpeech.LANG_AVAILABLE;
            }
            updateSpeechStatus(speechReady ? "Thai text-to-speech ready" : "Thai text-to-speech unavailable",
                    speechReady);
        }));
        buildScreen();
        updateSpeechStatus("Initializing Thai text-to-speech", false);
        transition(AssistantStateMachine.Event.INITIALIZATION_COMPLETE);
        if (tts != null) {
            tts.setOnUtteranceProgressListener(new UtteranceProgressListener() {
                @Override public void onStart(String utteranceId) {
                    runOnUiThread(() -> {
                        if (!destroyed && speechActive && utteranceId.equals(activeUtteranceId)) {
                            updateSpeechStatus("Speaking Thai response", true);
                            transition(AssistantStateMachine.Event.SPEECH_STARTED);
                        }
                    });
                }
                @Override public void onDone(String utteranceId) { finishSpeech(utteranceId, true); }
                @Override public void onError(String utteranceId) { finishSpeech(utteranceId, false); }
                private void finishSpeech(String utteranceId, boolean success) {
                    runOnUiThread(() -> {
                        if (!destroyed && hud != null && utteranceId.equals(activeUtteranceId)) {
                            speechActive = false;
                            activeUtteranceId = null;
                            if (speechFocus != null) speechFocus.release();
                            updateSpeechStatus(success ? "Speech finished" : "Speech playback failed", success);
                            transition(success ? AssistantStateMachine.Event.SPEECH_COMPLETED
                                    : AssistantStateMachine.Event.FAILURE);
                        }
                    });
                }
            });
        }
    }

    private int dp(int value) {
        return Math.round(getResources().getDisplayMetrics().density * value);
    }

    private boolean transition(AssistantStateMachine.Event event) {
        boolean accepted = assistantState.transition(event);
        if (hud != null) {
            AssistantStateMachine.State current = assistantState.state();
            hud.setState(JarvisHudView.State.valueOf(current.name()));
            if (current != AssistantStateMachine.State.PAUSED) {
                sendRendererState(current == AssistantStateMachine.State.INITIALIZING
                        ? "DISCONNECTED" : current.name());
            }
        }
        return accepted;
    }

    private boolean prepareUserOperation() {
        if (busy || assistantState.state() == AssistantStateMachine.State.PAUSED
                || assistantState.state() == AssistantStateMachine.State.INITIALIZING) return false;
        if (assistantState.state() == AssistantStateMachine.State.ERROR) {
            transition(AssistantStateMachine.Event.RETRY);
        }
        if (assistantState.state() == AssistantStateMachine.State.SPEAKING) {
            speechActive = false;
            activeUtteranceId = null;
            if (tts != null) tts.stop();
            if (speechFocus != null) speechFocus.release();
            transition(AssistantStateMachine.Event.CANCEL);
        }
        return true;
    }

    private GradientDrawable surface(int fill, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(radius));
        return drawable;
    }

    private TextView text(String value, int sp, int color, boolean bold) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        if (bold) view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return view;
    }

    private void addSpace(LinearLayout parent, int height) {
        View space = new View(this);
        parent.addView(space, new LinearLayout.LayoutParams(1, dp(height)));
    }

    private EditText edit(String hint, boolean secret) {
        EditText view = new EditText(this);
        view.setSingleLine(true);
        view.setTextColor(TEXT);
        view.setHintTextColor(SUBTLE);
        view.setTextSize(14);
        view.setHint(hint);
        view.setPadding(dp(14), dp(12), dp(14), dp(12));
        view.setBackground(surface(BACKGROUND, 12));
        if (secret) view.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return view;
    }

    private Button action(String title, int fill) {
        Button button = new Button(this);
        button.setText(title);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setBackground(surface(fill, 12));
        button.setMinHeight(dp(50));
        return button;
    }

    private void updateSpeechStatus(String message, boolean success) {
        if (speechStatus == null) return;
        speechStatus.setText("Voice / TTS: " + message);
        speechStatus.setTextColor(success ? SUCCESS : Color.rgb(255, 143, 154));
    }

    private void addWorkflowBuilder(LinearLayout root) {
        root.addView(text("VISUAL SEQUENCE BUILDER", 12, SUBTLE, true));
        addSpace(root, 6);
        root.addView(text("Preview only · does not execute or contact a service", 13, SUBTLE, false));
        addSpace(root, 10);
        workflowTitle = edit("Step title", false);
        workflowTitle.setTag("zeaz:workflow-title");
        root.addView(workflowTitle, new LinearLayout.LayoutParams(-1, dp(50)));
        addSpace(root, 8);
        workflowDependencies = edit("Depends on step IDs (comma separated)", false);
        workflowDependencies.setTag("zeaz:workflow-dependencies");
        root.addView(workflowDependencies, new LinearLayout.LayoutParams(-1, dp(50)));
        addSpace(root, 8);
        Button add = action("Add workflow step", PANEL);
        add.setTag("zeaz:workflow-add");
        root.addView(add, new LinearLayout.LayoutParams(-1, dp(48)));
        add.setOnClickListener(view -> {
            String titleValue = workflowTitle.getText().toString().trim();
            String id = "step-" + (++workflowSequence);
            java.util.List<String> dependencies = new ArrayList<>();
            for (String dependency : workflowDependencies.getText().toString().split(","))
                if (!dependency.trim().isEmpty()) dependencies.add(dependency.trim());
            try {
                workflow.add(id, titleValue, dependencies);
                addWorkflowCard(id, titleValue, dependencies);
                workflowTitle.setText("");
                workflowDependencies.setText("");
                renderWorkflowPreview();
            } catch (IllegalArgumentException error) {
                setWorkflowPreview("Cannot add step: " + error.getMessage(), false);
            }
        });
        addSpace(root, 10);
        workflowCards = new LinearLayout(this);
        workflowCards.setOrientation(LinearLayout.VERTICAL);
        workflowCards.setTag("zeaz:workflow-cards");
        root.addView(workflowCards, new LinearLayout.LayoutParams(-1, -2));
        Button preview = action("Validate and preview workflow", ACCENT);
        preview.setTag("zeaz:workflow-preview");
        root.addView(preview, new LinearLayout.LayoutParams(-1, dp(48)));
        TextView result = text("Add steps to preview their dependency order.", 13, SUBTLE, false);
        result.setTag("zeaz:workflow-result");
        result.setPadding(dp(4), dp(10), dp(4), dp(10));
        root.addView(result);
        preview.setOnClickListener(view -> renderWorkflowPreview());
    }

    private void addWorkflowCard(String id, String titleValue, java.util.List<String> dependencies) {
        TextView card = text(id + "  ·  " + titleValue + "\nDepends on: "
                + (dependencies.isEmpty() ? "none" : android.text.TextUtils.join(", ", dependencies)),
                14, TEXT, true);
        card.setContentDescription("Workflow step " + id + ": " + titleValue + ". Depends on: "
                + (dependencies.isEmpty() ? "none" : android.text.TextUtils.join(", ", dependencies)));
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        card.setBackground(surface(PANEL, 14));
        workflowCards.addView(card, new LinearLayout.LayoutParams(-1, -2));
        TextView connector = text("↓", 18, SUCCESS, true);
        connector.setGravity(Gravity.CENTER);
        workflowCards.addView(connector, new LinearLayout.LayoutParams(-1, dp(30)));
    }

    private void renderWorkflowPreview() {
        WorkflowSequenceModel.Validation validation = workflow.validate();
        if (!validation.isValid()) {
            setWorkflowPreview("Dependency validation failed:\n• "
                    + android.text.TextUtils.join("\n• ", validation.errors), false);
            return;
        }
        java.util.List<String> order = workflow.previewOrder();
        java.util.List<String> labels = new ArrayList<>();
        java.util.Map<String, String> titles = new java.util.HashMap<>();
        for (WorkflowSequenceModel.Step step : workflow.steps()) titles.put(step.id, step.title);
        for (int i = 0; i < order.size(); i++)
            labels.add((i + 1) + ". " + order.get(i) + " — " + titles.get(order.get(i)));
        setWorkflowPreview(order.isEmpty() ? "No steps to preview."
                : "Valid preview order (not executed):\n" + android.text.TextUtils.join("\n↓\n", labels), true);
    }

    private void setWorkflowPreview(String message, boolean valid) {
        View result = getWindow().getDecorView().findViewWithTag("zeaz:workflow-result");
        if (result instanceof TextView) {
            ((TextView) result).setText(message);
            ((TextView) result).setTextColor(valid ? SUCCESS : Color.rgb(255, 143, 154));
        }
    }

    private void buildScreen() {
        getWindow().getDecorView().setBackgroundColor(BACKGROUND);
        ScrollView scroll = new ScrollView(this);
        scroll.setTag("zeaz:viewport");
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(BACKGROUND);
        scroll.setClipToPadding(true);
        scroll.setVerticalScrollBarEnabled(true);
        scroll.setFitsSystemWindows(false);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(
                        WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(bars.left, bars.top, bars.right,
                        Math.max(bars.bottom, keyboard.bottom) + dp(16));
                return insets;
            });
        } else {
            scroll.setFitsSystemWindows(true);
        }
        LinearLayout root = new LinearLayout(this);
        root.setTag("zeaz:content");
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BACKGROUND);
        root.setPadding(dp(20), dp(28), dp(20), dp(24));
        scroll.addView(root);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            scroll.post(() -> {
                if (destroyed || !scroll.isAttachedToWindow()) return;
                android.view.WindowInsetsController controller = scroll.getWindowInsetsController();
                if (controller != null) {
                    controller.setSystemBarsAppearance(0,
                            android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                            | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
                }
                scroll.requestApplyInsets();
            });
        }

        root.addView(text("ZEAZ  /  ULTIMATE", 13, SUCCESS, true));
        addSpace(root, 8);
        TextView title = text("Your AI companion", 29, TEXT, true);
        title.setTag("zeaz:title");
        root.addView(title);
        addSpace(root, 5);
        root.addView(text("Private gateway · Thai voice · Local AI", 13, SUBTLE, false));
        addSpace(root, 18);
        hud = new JarvisHudView(this);
        root.addView(hud, new LinearLayout.LayoutParams(-1, dp(226)));
        CheckBox reducedMotion = new CheckBox(this);
        reducedMotion.setTag("zeaz:reduced-motion");
        reducedMotion.setText("Reduce avatar motion");
        reducedMotion.setTextColor(TEXT);
        reducedMotion.setChecked(getPreferences(MODE_PRIVATE).getBoolean("reduce_motion", false));
        hud.setReducedMotionEnabled(reducedMotion.isChecked());
        reducedMotion.setOnCheckedChangeListener((button, checked) -> {
            hud.setReducedMotionEnabled(checked);
            getPreferences(MODE_PRIVATE).edit().putBoolean("reduce_motion", checked).apply();
        });
        root.addView(reducedMotion);
        addSpace(root, 18);

        LinearLayout connection = new LinearLayout(this);
        connection.setOrientation(LinearLayout.VERTICAL);
        connection.setPadding(dp(16), dp(16), dp(16), dp(16));
        connection.setBackground(surface(PANEL, 18));
        root.addView(connection, new LinearLayout.LayoutParams(-1, -2));

        status = text("●  Ready to connect", 14, SUCCESS, true);
        connection.addView(status);
        addSpace(connection, 7);
        connection.addView(text("Connect using your authenticated HTTPS gateway.", 12, SUBTLE, false));
        addSpace(connection, 14);
        endpoint = edit("https://your-gateway.example.com", false);
        endpoint.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        endpoint.setText(getPreferences(MODE_PRIVATE).getString("endpoint", ""));
        connection.addView(endpoint, new LinearLayout.LayoutParams(-1, dp(50)));
        addSpace(connection, 10);
        token = edit("Device access token (not saved)", true);
        connection.addView(token, new LinearLayout.LayoutParams(-1, dp(50)));

        addSpace(root, 24);
        root.addView(text("ASK ZEAZ", 12, SUBTLE, true));
        addSpace(root, 10);
        input = edit("What would you like to know?", false);
        input.setSingleLine(false);
        input.setMinLines(3);
        input.setGravity(Gravity.TOP);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        root.addView(input, new LinearLayout.LayoutParams(-1, -2));
        addSpace(root, 12);

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        root.addView(actions);
        Button voice = action("Voice input", PANEL);
        send = action("Send message", ACCENT);
        LinearLayout.LayoutParams half = new LinearLayout.LayoutParams(0, dp(52), 1);
        half.setMargins(0, 0, dp(8), 0);
        actions.addView(voice, half);
        actions.addView(send, new LinearLayout.LayoutParams(0, dp(52), 1));
        voice.setOnClickListener(v -> startVoice());
        send.setOnClickListener(v -> ask());
        speechStatus = text("Voice: ready · Thai TTS initializing", 13, SUBTLE, false);
        speechStatus.setTag("zeaz:speech-status");
        speechStatus.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        root.addView(speechStatus);

        addSpace(root, 12);
        intelligence = action("Analyze token (advisory only)", PANEL);
        root.addView(intelligence, new LinearLayout.LayoutParams(-1, dp(52)));
        intelligence.setOnClickListener(v -> analyzeToken());

        addSpace(root, 12);
        workforce = action("View zWorkforce status (read-only)", PANEL);
        root.addView(workforce, new LinearLayout.LayoutParams(-1, dp(52)));
        workforce.setOnClickListener(v -> loadWorkforceSummary());

        addSpace(root, 24);
        root.addView(text("AI RESPONSE", 12, SUBTLE, true));
        addSpace(root, 10);
        LinearLayout response = new LinearLayout(this);
        response.setOrientation(LinearLayout.VERTICAL);
        response.setPadding(dp(16), dp(18), dp(16), dp(16));
        response.setBackground(surface(PANEL, 18));
        root.addView(response, new LinearLayout.LayoutParams(-1, -2));
        output = text("Responses will appear here. Configure the gateway above to get started.", 16, TEXT, false);
        output.setMinHeight(dp(92));
        output.setTextIsSelectable(true);
        response.addView(output);
        addSpace(response, 15);
        speak = action("Speak response in Thai", Color.rgb(48, 61, 86));
        response.addView(speak, new LinearLayout.LayoutParams(-1, dp(48)));
        speak.setOnClickListener(v -> {
            if (!prepareUserOperation()) return;
            if (!speechReady || tts == null || destroyed) {
                Toast.makeText(this, "Thai text-to-speech unavailable", Toast.LENGTH_SHORT).show();
                updateSpeechStatus("Thai text-to-speech unavailable", false);
                transition(AssistantStateMachine.Event.FAILURE);
                return;
            }
            if (speechFocus == null || !speechFocus.acquire()) {
                Toast.makeText(this, "Audio focus unavailable", Toast.LENGTH_SHORT).show();
                updateSpeechStatus("Audio focus unavailable", false);
                transition(AssistantStateMachine.Event.FAILURE);
                return;
            }
            speechActive = true;
            activeUtteranceId = "zeaz-response-" + (++utteranceGeneration);
            transition(AssistantStateMachine.Event.SPEECH_STARTED);
            updateSpeechStatus("Starting Thai speech", true);
            int result = tts.speak(output.getText().toString(), TextToSpeech.QUEUE_FLUSH,
                    null, activeUtteranceId);
            if (result == TextToSpeech.ERROR) {
                speechActive = false;
                activeUtteranceId = null;
                speechFocus.release();
                updateSpeechStatus("Speech playback failed to start", false);
                transition(AssistantStateMachine.Event.FAILURE);
            }
        });
        addSpace(root, 10);
        openRenderer = action("Open UE 3D Avatar", Color.rgb(22, 91, 112));
        openRenderer.setTag("zeaz:open-renderer");
        root.addView(openRenderer, new LinearLayout.LayoutParams(-1, dp(48)));
        openRenderer.setOnClickListener(v -> {
            try {
                if (!HumandroidRendererBridge.launch(this,
                        assistantState.state() == AssistantStateMachine.State.THINKING ? "THINKING" : "IDLE")) {
                    Toast.makeText(this, "Install the Humandroid renderer app first", Toast.LENGTH_SHORT).show();
                }
            } catch (SecurityException ex) {
                Toast.makeText(this, "Could not open the renderer. Check its install and signing configuration.",
                        Toast.LENGTH_LONG).show();
            }
        });
        addSpace(root, 24);
        addWorkflowBuilder(root);
        addSpace(root, 20);
        root.addView(text("Gateway credentials stay in memory for this session only. Requests use HTTPS.", 12, SUBTLE, false));
        addSpace(root, 48);
    }

    private void startVoice() {
        if (!prepareUserOperation()) return;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, "th-TH");
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        try {
            if (!transition(AssistantStateMachine.Event.LISTENING_STARTED)) return;
            updateSpeechStatus("Listening for Thai speech", true);
            startActivityForResult(intent, VOICE_REQUEST);
        } catch (Exception ex) {
            status.setText("●  Speech recognition unavailable");
            updateSpeechStatus("Thai speech recognition unavailable", false);
            transition(AssistantStateMachine.Event.FAILURE);
        }
    }

    private void setBusy(boolean value) {
        busy = value;
        send.setEnabled(!value);
        send.setAlpha(value ? 0.6f : 1f);
        if (intelligence != null) {
            intelligence.setEnabled(!value);
            intelligence.setAlpha(value ? 0.6f : 1f);
        }
        if (workforce != null) {
            workforce.setEnabled(!value);
            workforce.setAlpha(value ? 0.6f : 1f);
        }
    }

    private void loadWorkforceSummary() {
        if (busy) return;
        String base = endpoint.getText().toString().trim();
        String credential = token.getText().toString().trim();
        if (credential.isEmpty()) {
            status.setText("●  Device token required");
            return;
        }
        setBusy(true);
        status.setText("●  Loading read-only zWorkforce status...");
        output.setText("Fetching tenant-scoped agent and task summaries…");
        new Thread(() -> {
            String summary;
            boolean success = false;
            try {
                summary = WorkforceClient.fetchSummary(base, credential);
                success = true;
            } catch (Exception ex) {
                summary = "zWorkforce status unavailable (" + ex.getMessage() + ").";
            }
            final String response = summary;
            final boolean ok = success;
            runOnUiThread(() -> {
                if (destroyed || isFinishing()) return;
                output.setText(response);
                status.setText(ok ? "●  Read-only zWorkforce status received" : "●  zWorkforce status unavailable");
                setBusy(false);
            });
        }).start();
    }

    private void sendRendererState(String state) {
        if (destroyed) return;
        try {
            HumandroidRendererBridge.sendState(this, state, 0.0f);
        } catch (SecurityException ignored) {
            // The optional renderer must not block the native assistant when signatures differ.
        }
    }

    private void handleSpeechFocusLoss() {
        runOnUiThread(() -> {
            if (destroyed || !speechActive) return;
            speechActive = false;
            activeUtteranceId = null;
            if (tts != null) tts.stop();
            if (speechFocus != null) speechFocus.release();
            transition(AssistantStateMachine.Event.CANCEL);
        });
    }

    private void analyzeToken() {
        if (busy) return;
        String base = endpoint.getText().toString().trim();
        String credential = token.getText().toString().trim();
        String value = input.getText().toString().trim();
        String[] fields = value.split(":", 3);
        URL target;
        try {
            target = new URL(base.replaceAll("/+$", "") + "/v1/analyze");
            if (!"https".equalsIgnoreCase(target.getProtocol())
                    || target.getHost().isEmpty()
                    || target.getUserInfo() != null
                    || (target.getPort() != -1 && target.getPort() != 443)
                    || !target.getPath().equals("/v1/analyze")
                    || target.getQuery() != null || target.getRef() != null) {
                throw new IllegalArgumentException("Invalid gateway origin");
            }
        } catch (Exception ex) {
            status.setText("●  Enter a valid HTTPS gateway origin");
            return;
        }
        if (credential.isEmpty() || fields.length != 3
                || fields[0].trim().isEmpty() || fields[1].trim().isEmpty()
                || fields[2].trim().isEmpty()) {
            status.setText("●  Enter chain:symbol:address and a device token");
            return;
        }
        getPreferences(MODE_PRIVATE).edit().putString("endpoint", base).apply();
        if (!prepareUserOperation()
                || !transition(AssistantStateMachine.Event.REQUEST_STARTED)) return;
        setBusy(true);
        status.setText("●  Analyzing token (advisory only)...");
        output.setText("Retrieving advisory token intelligence...");
        final int generation = ++requestGeneration;
        new Thread(() -> {
            String result;
            boolean success = false;
            try {
                result = IntelligenceClient.analyze(base, credential,
                        fields[1], fields[0], fields[2]);
                success = true;
            } catch (Exception ex) {
                String message = ex.getMessage();
                result = message != null && message.matches("Intelligence API HTTP [0-9]{3}")
                        ? "Token analysis unavailable: " + message
                        : "Token analysis unavailable (" + ex.getClass().getSimpleName() + ").";
            }
            final String response = result;
            final boolean ok = success;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || generation != requestGeneration) return;
                output.setText(response);
                status.setText(ok ? "●  Advisory analysis received" : "●  Advisory analysis failed");
                setBusy(false);
                transition(ok ? AssistantStateMachine.Event.RESPONSE_COMPLETED
                        : AssistantStateMachine.Event.FAILURE);
            });
        }).start();
    }

    private void ask() {
        if (busy) return;
        String base = endpoint.getText().toString().trim();
        String credential = token.getText().toString().trim();
        String message = input.getText().toString().trim();
        URL target;
        try {
            target = new URL(base.replaceAll("/+$", "") + "/v1/chat");
            if (!"https".equalsIgnoreCase(target.getProtocol())
                    || target.getHost().isEmpty()
                    || target.getUserInfo() != null
                    || target.getPort() != -1 && target.getPort() != 443
                    || !target.getPath().equals("/v1/chat")
                    || target.getQuery() != null || target.getRef() != null) throw new IllegalArgumentException();
        } catch (Exception ex) {
            status.setText("●  Enter a valid HTTPS gateway origin");
            return;
        }
        if (credential.isEmpty() || message.isEmpty()) {
            status.setText("●  Device token and message required");
            return;
        }
        getPreferences(MODE_PRIVATE).edit().putString("endpoint", base).apply();
        if (!prepareUserOperation()
                || !transition(AssistantStateMachine.Event.REQUEST_STARTED)) return;
        setBusy(true);
        status.setText("●  Thinking...");
        output.setText("ZEAZ is preparing a response…");
        final int generation = ++requestGeneration;
        new Thread(() -> {
            HttpURLConnection connection = null;
            StringBuilder streamedAnswer = new StringBuilder();
            String answer;
            boolean success = false;
            try {
                connection = (HttpURLConnection) target.openConnection();
                activeChatConnection = connection;
                if (destroyed || generation != requestGeneration) return;
                connection.setInstanceFollowRedirects(false);
                connection.setConnectTimeout(10000);
                connection.setReadTimeout(15000);
                connection.setRequestMethod("POST");
                connection.setDoOutput(true);
                connection.setRequestProperty("Authorization", "Bearer " + credential);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Accept", "text/event-stream");
                connection.setRequestProperty("X-ZEAZ-Stream-Version", "1");
                byte[] payload = new JSONObject().put("message", message).toString().getBytes(StandardCharsets.UTF_8);
                try (OutputStream os = connection.getOutputStream()) { os.write(payload); }
                int code = connection.getResponseCode();
                if (code >= 200 && code < 300) {
                    String contentType = connection.getContentType();
                    if (contentType == null || !"text/event-stream".equalsIgnoreCase(
                            contentType.split(";", 2)[0].trim())) {
                        throw new IllegalStateException("Unexpected gateway response type");
                    }
                    try (InputStream stream = connection.getInputStream()) {
                        AssistantStreamParser.parse(stream, delta -> {
                            streamedAnswer.append(delta);
                            String snapshot = streamedAnswer.toString();
                            runOnUiThread(() -> {
                                if (destroyed || isFinishing() || generation != requestGeneration) return;
                                if (assistantState.state() == AssistantStateMachine.State.THINKING) {
                                    transition(AssistantStateMachine.Event.STREAM_STARTED);
                                }
                                status.setText("●  Connected · Streaming response");
                                output.setText(snapshot);
                            });
                        });
                    }
                    answer = streamedAnswer.toString();
                    if (answer.trim().isEmpty()) throw new IllegalStateException("Empty reply");
                    success = true;
                } else {
                    answer = code == 401 ? "Authentication failed. Check your device token."
                            : "Gateway returned HTTP " + code + ". Check your connection.";
                }
            } catch (Exception ex) {
                answer = "Could not complete AI Gateway stream (" + ex.getClass().getSimpleName()
                        + "). Please retry.";
            } finally {
                if (connection != null) {
                    if (activeChatConnection == connection) activeChatConnection = null;
                    connection.disconnect();
                }
            }
            final String reply = answer;
            final boolean ok = success;
            runOnUiThread(() -> {
                if (destroyed || isFinishing() || generation != requestGeneration) return;
                output.setText(reply);
                status.setText(ok ? "●  Connected · Response received" : "●  Gateway request failed");
                setBusy(false);
                transition(ok ? AssistantStateMachine.Event.RESPONSE_COMPLETED
                        : AssistantStateMachine.Event.FAILURE);
            });
        }).start();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == VOICE_REQUEST && resultCode == RESULT_OK && data != null) {
            ArrayList<String> results = data.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS);
            if (results != null && !results.isEmpty() && !results.get(0).trim().isEmpty()) {
                transition(AssistantStateMachine.Event.TRANSCRIPTION_STARTED);
                updateSpeechStatus("Thai transcription received", true);
                input.setText(results.get(0));
                transition(AssistantStateMachine.Event.TRANSCRIPTION_COMPLETED);
                status.setText("●  Thai speech recognized");
            } else {
                updateSpeechStatus("No Thai transcript returned", false);
                transition(AssistantStateMachine.Event.CANCEL);
            }
        } else if (requestCode == VOICE_REQUEST) {
            updateSpeechStatus(resultCode == RESULT_CANCELED
                    ? "Speech recognition cancelled" : "Speech recognition failed", false);
            transition(AssistantStateMachine.Event.CANCEL);
        }
    }

    @Override protected void onResume() {
        super.onResume();
        if (hud != null) {
            hud.setResumed(true);
            hud.refreshMotionSettings();
            hud.setReducedMotionEnabled(getPreferences(MODE_PRIVATE).getBoolean("reduce_motion", false));
        }
        if (assistantState.state() == AssistantStateMachine.State.PAUSED) {
            transition(AssistantStateMachine.Event.RESUME);
        }
    }

    @Override protected void onPause() {
        if (speechActive) {
            speechActive = false;
            activeUtteranceId = null;
            if (tts != null) tts.stop();
            if (speechFocus != null) speechFocus.release();
            transition(AssistantStateMachine.Event.CANCEL);
        }
        if (hud != null) hud.setResumed(false);
        transition(AssistantStateMachine.Event.PAUSE);
        super.onPause();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        requestGeneration++;
        HttpURLConnection connection = activeChatConnection;
        activeChatConnection = null;
        if (connection != null) connection.disconnect();
        speechActive = false;
        activeUtteranceId = null;
        speechReady = false;
        if (tts != null) { tts.stop(); tts.shutdown(); tts = null; }
        if (speechFocus != null) speechFocus.release();
        super.onDestroy();
    }
}
