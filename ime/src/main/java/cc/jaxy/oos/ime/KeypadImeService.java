package cc.jaxy.oos.ime;

import android.content.Intent;
import android.graphics.Typeface;
import android.icu.text.BreakIterator;
import android.inputmethodservice.InputMethodService;
import android.os.Handler;
import android.os.Looper;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import cc.jaxy.oos.common.KeyNavigation;
import cc.jaxy.oos.common.KeypadWorker;
import cc.jaxy.oos.ime.databinding.ImeBarBinding;

public final class KeypadImeService extends InputMethodService {
    private static final String TAG = "OrangeT9IME";
    private static final long MULTITAP_TIMEOUT_MS = 850L;
    private static final long SMART_PUNCT_TIMEOUT_MS = 1200L;

    private static final String[] MULTITAP_LATIN = {
            " 0", ".,?!'\"-:;/@1", "abc2", "def3", "ghi4", "jkl5", "mno6", "pqrs7", "tuv8", "wxyz9"
    };
    private static final String[] KEITAI_KANA = {
            "わをんー", "あいうえお", "かきくけこ", "さしすせそ", "たちつてと",
            "なにぬねの", "はひふへほ", "まみむめも", "やゆよ", "らりるれろ"
    };
    private static final Map<Character, Character> KANA_CYCLE = buildKanaCycle();

    private final ExecutorService loader = KeypadWorker.serial("T9Loader");
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Map<String, T9WordDict> wordDicts = new HashMap<>();
    private final Set<String> loadingDicts = new HashSet<>();
    private final BreakIterator characters = BreakIterator.getCharacterInstance();
    private PinyinEngine pinyinEngine;
    private ImeConfig.UserFreqStore userFreq;
    private ImeBarBinding binding;

    private List<ImeConfig.Mode> modes = new ArrayList<>();
    private int modeIndex;
    private String preferredMode;
    private boolean numericOnly;
    private boolean phoneField;
    private boolean pendingPhoneZero;
    private boolean passwordField;
    private boolean noLearning;
    private boolean noAutoCapField;
    private boolean inputActive;
    private int caseMode; // 0 = abc, 1 = Abc, 2 = ABC
    private int caseVisitedMask; // tracks case modes visited in current # cycle

    // Composing state
    private final StringBuilder digits = new StringBuilder();
    private final StringBuilder kanaBuf = new StringBuilder();
    private List<String> sylPills = Collections.emptyList();
    private String pinnedSyl;
    private boolean focusSyllables;
    private int sylIndex;
    private final List<PinyinEngine.Candidate> candidates = new ArrayList<>();
    private int candIndex;

    // Multi-tap & smart punctuation state
    private int mtDigit = -1;
    private int mtIdx;
    private long mtTime;
    private int punctIdx = -1;
    private long punctTime;
    private boolean longPoundHandled;
    private boolean longBackHandled;
    private final Set<Integer> consumedDownKeys = new HashSet<>();

    // Overlays: 0 = none, 1 = symbol/emoji picker, 2 = mode picker
    private int overlay;
    private int pickerTab; // 0=punct, 1=symbols, 2=emoji
    private int pickerPage;
    private int pickerCell;
    private int modePickerSel;

    @Override public void onCreate() {
        super.onCreate();
        userFreq = new ImeConfig.UserFreqStore(this);
        modes = ImeConfig.enabledModes(this);
    }

    @Override public void onDestroy() {
        loader.shutdownNow();
        main.removeCallbacksAndMessages(null);
        broadcastState(false, "");
        super.onDestroy();
    }

    @Override public View onCreateInputView() {
        binding = ImeBarBinding.inflate(getLayoutInflater());
        binding.modeBadge.setOnClickListener(v -> openModePicker());
        binding.tabPunct.setOnClickListener(v -> switchPickerTab(0));
        binding.tabSymbols.setOnClickListener(v -> switchPickerTab(1));
        binding.tabEmoji.setOnClickListener(v -> switchPickerTab(2));
        renderAll();
        return binding.getRoot();
    }

    @Override public boolean onEvaluateInputViewShown() {
        return inputActive;
    }

    @Override public boolean onEvaluateFullscreenMode() {
        return false;
    }

    @Override public void onComputeInsets(Insets outInsets) {
        super.onComputeInsets(outInsets);
        if (binding == null) return;
        int h = binding.getRoot().getHeight();
        int top = getWindow().getWindow().getDecorView().getHeight() - h;
        outInsets.contentTopInsets = top;
        outInsets.visibleTopInsets = top;
        outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_VISIBLE;
    }

    @Override public void onStartInput(EditorInfo info, boolean restarting) {
        super.onStartInput(info, restarting);
        resetComposing(false);
        pendingPhoneZero = false;
        overlay = 0;
        inputActive = info != null && info.inputType != InputType.TYPE_NULL;
        reloadModesPreservingSelection();
        classifyInputType(info);
        if (inputActive) {
            preloadCurrentDict();
            showWindow(true);
            updateInputViewShown();
            broadcastState(true, currentBadge());
        } else {
            hideWindow();
            broadcastState(false, "");
        }
        renderAll();
    }

    @Override public void onStartInputView(EditorInfo info, boolean restarting) {
        super.onStartInputView(info, restarting);
        renderAll();
        if (inputActive) broadcastState(true, currentBadge());
    }

    @Override public void onFinishInput() {
        resetComposing(false);
        pendingPhoneZero = false;
        overlay = 0;
        inputActive = false;
        hideWindow();
        broadcastState(false, "");
        renderAll();
        super.onFinishInput();
    }

    @Override public void onFinishInputView(boolean finishingInput) {
        if (finishingInput) {
            resetComposing(false);
            overlay = 0;
            broadcastState(false, "");
        }
        super.onFinishInputView(finishingInput);
    }

    private void reloadModesPreservingSelection() {
        modes = ImeConfig.enabledModes(this);
        modeIndex = 0;
        if (preferredMode != null) selectModeById(preferredMode);
    }

    private void classifyInputType(EditorInfo info) {
        numericOnly = false;
        phoneField = false;
        passwordField = false;
        noLearning = false;
        noAutoCapField = false;
        caseVisitedMask = 0;
        if (info == null) return;
        int cls = info.inputType & InputType.TYPE_MASK_CLASS;
        int var = info.inputType & InputType.TYPE_MASK_VARIATION;
        noLearning = (info.imeOptions & EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING) != 0;
        if (cls == InputType.TYPE_CLASS_NUMBER || cls == InputType.TYPE_CLASS_PHONE
                || cls == InputType.TYPE_CLASS_DATETIME) {
            numericOnly = true;
            phoneField = cls == InputType.TYPE_CLASS_PHONE;
            selectModeById("123");
            return;
        }
        if (cls == InputType.TYPE_CLASS_TEXT && (var == InputType.TYPE_TEXT_VARIATION_PASSWORD
                || var == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
                || var == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD)) {
            passwordField = true;
            noLearning = true;
            noAutoCapField = true;
            modes = java.util.Arrays.asList(ImeConfig.MODE_ABC, ImeConfig.MODE_123);
            selectModeById("abc");
            caseMode = 0;
            return;
        }
        if (cls == InputType.TYPE_CLASS_TEXT && (var == InputType.TYPE_TEXT_VARIATION_URI
                || var == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS
                || var == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
                || var == InputType.TYPE_TEXT_VARIATION_FILTER
                || (info.inputType & InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS) != 0)) {
            noAutoCapField = true;
        }
        caseMode = !noAutoCapField && ImeConfig.autoCap(this) && shouldAutoCap() ? 1 : 0;
    }

    private boolean supportsCase(ImeConfig.Mode m) {
        return "abc".equals(m.id) || (m.predictive && !"zh".equals(m.id) && !"ja".equals(m.id));
    }

    private void selectModeById(String id) {
        for (int i = 0; i < modes.size(); i++) {
            if (modes.get(i).id.equals(id)) {
                modeIndex = i;
                return;
            }
        }
    }

    private ImeConfig.Mode currentMode() {
        if (modes.isEmpty()) return ImeConfig.MODE_ABC;
        return modes.get(Math.max(0, Math.min(modeIndex, modes.size() - 1)));
    }

    private String currentBadge() {
        ImeConfig.Mode m = currentMode();
        if ("abc".equals(m.id)) {
            return caseMode == 2 ? "ABC" : caseMode == 1 ? "Abc" : "abc";
        }
        if (m.predictive && !"zh".equals(m.id) && !"ja".equals(m.id)) {
            if (caseMode == 2) return m.badge.toUpperCase(Locale.ROOT);
            if (caseMode == 1 && m.badge.length() >= 2) {
                return m.badge.substring(0, 1).toUpperCase(Locale.ROOT)
                        + m.badge.substring(1).toLowerCase(Locale.ROOT);
            }
            return m.badge.toLowerCase(Locale.ROOT);
        }
        return m.badge;
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level < TRIM_MEMORY_RUNNING_LOW) return;
        String active = inputActive ? currentMode().id : null;
        if (!"zh".equals(active)) pinyinEngine = null;
        wordDicts.keySet().removeIf(id -> !id.equals(active));
    }

    private boolean needsDictionary(String id) {
        return inputActive && !loader.isShutdown() && id.equals(currentMode().id);
    }

    private void preloadCurrentDict() {
        ImeConfig.Mode m = currentMode();
        if (!m.predictive) return;
        String id = m.id;
        if ("zh".equals(id) ? pinyinEngine != null : wordDicts.containsKey(id)) return;
        if (!loadingDicts.add(id)) return;
        if ("zh".equals(id)) {
            loader.execute(() -> {
                try {
                    PinyinEngine eng = PinyinEngine.load(getAssets(), "dicts/zh.t9p");
                    main.post(() -> {
                        loadingDicts.remove(id);
                        if (!needsDictionary(id)) return;
                        pinyinEngine = eng;
                        if (digits.length() > 0) requery();
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Failed to load zh.t9p", e);
                    main.post(() -> loadingDicts.remove(id));
                }
            });
        } else {
            String file = "ja".equals(id) ? "dicts/ja.t9j" : "dicts/" + id + ".t9d";
            loader.execute(() -> {
                try {
                    T9WordDict dict = T9WordDict.load(getAssets(), id, file);
                    main.post(() -> {
                        loadingDicts.remove(id);
                        if (!needsDictionary(id)) return;
                        wordDicts.clear();
                        wordDicts.put(id, dict);
                        if (digits.length() > 0 || kanaBuf.length() > 0) requery();
                    });
                } catch (Exception e) {
                    Log.e(TAG, "Failed to load " + file, e);
                    main.post(() -> loadingDicts.remove(id));
                }
            });
        }
    }

    private void vibrateTick() {
        if (!ImeConfig.vibrateEnabled(this)) return;
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) {
            v.vibrate(VibrationEffect.createOneShot(12, VibrationEffect.DEFAULT_AMPLITUDE));
        }
    }

    private void broadcastState(boolean visible, String badge) {
        Intent i = new Intent(ImeConfig.ACTION_IME_STATE)
                .setPackage("com.android.systemui")
                .putExtra("visible", visible)
                .putExtra("badge", badge);
        sendBroadcast(i);
    }

    // ==================== Hardware Key Handling ====================

    @Override public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (KeyNavigation.isVolumeKey(keyCode)) return false;
        if (!inputActive) return super.onKeyDown(keyCode, event);
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return super.onKeyDown(keyCode, event);

        if (handleKeyDownInternal(keyCode, event, ic)) {
            consumedDownKeys.add(keyCode);
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    private boolean handleKeyDownInternal(int keyCode, KeyEvent event, InputConnection ic) {
        // Numeric/Phone/Date fields: pass digits, *, # directly with minimal interference
        if (numericOnly) {
            if (phoneField && keyCode == KeyEvent.KEYCODE_0) {
                if (event.getRepeatCount() == 0) pendingPhoneZero = true;
                return true;
            }
            if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
                if (event.getRepeatCount() == 0) {
                    ic.commitText(Integer.toString(keyCode - KeyEvent.KEYCODE_0), 1);
                    vibrateTick();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_STAR) {
                if (event.getRepeatCount() == 0) ic.commitText("*", 1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_POUND) {
                if (event.getRepeatCount() == 0) ic.commitText("#", 1);
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DEL) {
                deletePreviousCharacter(ic);
                vibrateTick();
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_ENDCALL) {
                if (event.getRepeatCount() == 0) {
                    if (deletePreviousCharacter(ic)) {
                        vibrateTick();
                        return true;
                    }
                    return false;
                }
                return consumedDownKeys.contains(KeyEvent.KEYCODE_ENDCALL);
            }
            if (keyCode == KeyEvent.KEYCODE_BACK) {
                return event.getRepeatCount() == 0 ? deletePreviousCharacter(ic)
                        : consumedDownKeys.contains(KeyEvent.KEYCODE_BACK);
            }
            return false;
        }

        // Overlay 1: Symbol / Emoji picker
        if (overlay == 1) return handlePickerKeyDown(keyCode, event, ic);

        // Overlay 2: Quick Mode picker
        if (overlay == 2) return handleModePickerKeyDown(keyCode, event);

        // # key: short press cycles mode, long press opens Mode Picker
        if (keyCode == KeyEvent.KEYCODE_POUND) {
            if (event.getRepeatCount() == 0) {
                longPoundHandled = false;
            } else if (!longPoundHandled && event.getRepeatCount() == 1) {
                longPoundHandled = true;
                commitActiveIfComposing(ic);
                openModePicker();
            }
            return true;
        }

        // * key: in Japanese composing cycles dakuten/small kana; otherwise opens Symbol/Emoji picker
        if (keyCode == KeyEvent.KEYCODE_STAR) {
            if (event.getRepeatCount() == 0) {
                if ("ja".equals(currentMode().id) && kanaBuf.length() > 0) {
                    cycleLastKana();
                } else {
                    commitActiveIfComposing(ic);
                    openSymbolPicker();
                }
                vibrateTick();
            }
            return true;
        }

        // BACK key: smart delete when composing or when text precedes cursor; long-press clears/passes through
        if (keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.getRepeatCount() == 0) {
                longBackHandled = false;
                if (isComposing()) {
                    deleteLastComposing(ic);
                    vibrateTick();
                    return true;
                }
                if (deletePreviousCharacter(ic)) {
                    resetMultiTap();
                    vibrateTick();
                    return true;
                }
                return false;
            } else {
                if (isComposing()) {
                    resetComposing(true);
                    longBackHandled = true;
                    return true;
                }
                if (!longBackHandled) deletePreviousCharacter(ic);
                return true;
            }
        }

        if (keyCode == KeyEvent.KEYCODE_DEL) {
            if (event.getRepeatCount() == 0) {
                longBackHandled = false;
                if (isComposing()) {
                    deleteLastComposing(ic);
                    vibrateTick();
                } else if (deletePreviousCharacter(ic)) {
                    resetMultiTap();
                    vibrateTick();
                }
            } else {
                if (isComposing()) {
                    resetComposing(true);
                    longBackHandled = true;
                } else if (!longBackHandled && deletePreviousCharacter(ic)) {
                    resetMultiTap();
                }
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_ENDCALL) {
            if (event.getRepeatCount() == 0) {
                longBackHandled = false;
                if (isComposing()) {
                    deleteLastComposing(ic);
                    vibrateTick();
                    return true;
                }
                if (deletePreviousCharacter(ic)) {
                    resetMultiTap();
                    vibrateTick();
                    return true;
                }
                return false;
            }
            return consumedDownKeys.contains(KeyEvent.KEYCODE_ENDCALL);
        }

        // Navigation when composing
        if (isComposing()) {
            if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
                if (focusSyllables && !sylPills.isEmpty()) {
                    sylIndex = (sylIndex + sylPills.size() - 1) % sylPills.size();
                    pinnedSyl = sylPills.get(sylIndex);
                    requery();
                } else if (!candidates.isEmpty()) {
                    candIndex = (candIndex + candidates.size() - 1) % candidates.size();
                    syncComposingPreview(ic);
                    renderAll();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
                if (focusSyllables && !sylPills.isEmpty()) {
                    sylIndex = (sylIndex + 1) % sylPills.size();
                    pinnedSyl = sylPills.get(sylIndex);
                    requery();
                } else if (!candidates.isEmpty()) {
                    candIndex = (candIndex + 1) % candidates.size();
                    syncComposingPreview(ic);
                    renderAll();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
                if (!sylPills.isEmpty()) {
                    focusSyllables = !focusSyllables;
                    if (focusSyllables) {
                        sylIndex = Math.max(0, Math.min(sylIndex, sylPills.size() - 1));
                        pinnedSyl = sylPills.get(sylIndex);
                        requery();
                    } else {
                        pinnedSyl = null;
                        requery();
                    }
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
                if (focusSyllables) {
                    focusSyllables = false;
                    renderAll();
                } else if (candidates.size() > 4) {
                    candIndex = Math.min(candidates.size() - 1, candIndex + 4);
                    syncComposingPreview(ic);
                    renderAll();
                }
                return true;
            }
            if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
                if (event.getRepeatCount() == 0) {
                    if (focusSyllables) {
                        focusSyllables = false;
                        renderAll();
                    } else {
                        commitSelectedCandidate(ic, false);
                    }
                    vibrateTick();
                }
                return true;
            }
        }

        // Digits 0..9
        if (keyCode >= KeyEvent.KEYCODE_0 && keyCode <= KeyEvent.KEYCODE_9) {
            if (event.getRepeatCount() == 0) {
                handleDigit(keyCode - KeyEvent.KEYCODE_0, event.getEventTime(), ic);
                vibrateTick();
            }
            return true;
        }

        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT || keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                || keyCode == KeyEvent.KEYCODE_DPAD_UP || keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            resetMultiTap();
        }
        return false;
    }

    @Override public boolean onKeyUp(int keyCode, KeyEvent event) {
        if (KeyNavigation.isVolumeKey(keyCode)) return false;
        boolean wasConsumed = consumedDownKeys.remove(keyCode);
        if (wasConsumed) {
            if (keyCode == KeyEvent.KEYCODE_0 && pendingPhoneZero) {
                pendingPhoneZero = false;
                InputConnection ic = getCurrentInputConnection();
                if (inputActive && phoneField && ic != null && !event.isCanceled()) {
                    boolean held = event.getEventTime() - event.getDownTime()
                            >= ViewConfiguration.getLongPressTimeout();
                    ic.commitText(held ? "+" : "0", 1);
                    vibrateTick();
                }
            }
            if (inputActive && !numericOnly && overlay == 0 && keyCode == KeyEvent.KEYCODE_POUND) {
                if (!longPoundHandled && !event.isCanceled()) {
                    handleShortPound();
                    vibrateTick();
                }
            }
            return true;
        }
        if (!inputActive) return super.onKeyUp(keyCode, event);
        if (overlay != 0) return true;
        return super.onKeyUp(keyCode, event);
    }

    private void handleDigit(int d, long eventTime, InputConnection ic) {
        caseVisitedMask = 0;
        ImeConfig.Mode m = currentMode();
        if ("123".equals(m.id)) {
            resetMultiTap();
            ic.commitText(Integer.toString(d), 1);
            return;
        }
        if ("abc".equals(m.id)) {
            handleMultiTap(d, eventTime, ic);
            return;
        }
        if ("ja".equals(m.id)) {
            handleJapaneseDigit(d, eventTime, ic);
            return;
        }
        // Predictive T9 (zh, en, fr, de, es, ru)
        if (d == 0) {
            if (isComposing()) {
                commitSelectedCandidate(ic, !"zh".equals(m.id));
            } else {
                ic.commitText(" ", 1);
            }
            return;
        }
        if (d == 1) {
            if (isComposing()) commitSelectedCandidate(ic, false);
            cycleSmartPunct(eventTime, ic);
            return;
        }
        // Digits 2..9
        punctIdx = -1;
        if (digits.length() < 24) {
            digits.append(d);
            pinnedSyl = null;
            focusSyllables = false;
            requery();
        }
    }

    private void cycleSmartPunct(long now, InputConnection ic) {
        String[] set = "zh".equals(currentMode().id)
                ? SymbolEmojiData.SMART_PUNCT_ZH : SymbolEmojiData.SMART_PUNCT_LATIN;
        if (punctIdx >= 0 && now - punctTime <= SMART_PUNCT_TIMEOUT_MS) {
            ic.deleteSurroundingText(1, 0);
            punctIdx = (punctIdx + 1) % set.length;
        } else {
            punctIdx = 0;
        }
        ic.commitText(set[punctIdx], 1);
        punctTime = now;
    }

    private void handleMultiTap(int d, long now, InputConnection ic) {
        String opts = MULTITAP_LATIN[d];
        if (d == mtDigit && now - mtTime <= MULTITAP_TIMEOUT_MS) {
            ic.deleteSurroundingText(1, 0);
            mtIdx = (mtIdx + 1) % opts.length();
        } else {
            mtIdx = 0;
            if (caseMode == 1 && mtDigit != -1 && (!ImeConfig.autoCap(this) || !shouldAutoCap())) {
                caseMode = 0;
                broadcastState(inputActive, currentBadge());
            }
        }
        String ch = opts.substring(mtIdx, mtIdx + 1);
        if (caseMode >= 1) ch = ch.toUpperCase(Locale.ROOT);
        ic.commitText(ch, 1);
        mtDigit = d;
        mtTime = now;
        if (caseMode == 1) {
            // Auto-drop one-shot Shift after committing first letter unless cycling same key
            main.removeCallbacks(dropShiftRunnable);
            main.postDelayed(dropShiftRunnable, MULTITAP_TIMEOUT_MS + 50);
        }
        renderAll();
    }

    private final Runnable dropShiftRunnable = () -> {
        if (caseMode == 1 && (!ImeConfig.autoCap(this) || !shouldAutoCap())) {
            caseMode = 0;
            renderAll();
            broadcastState(inputActive, currentBadge());
        }
    };

    private void handleJapaneseDigit(int d, long now, InputConnection ic) {
        String opts = KEITAI_KANA[d];
        if (d == mtDigit && now - mtTime <= MULTITAP_TIMEOUT_MS && kanaBuf.length() > 0) {
            mtIdx = (mtIdx + 1) % opts.length();
            kanaBuf.setCharAt(kanaBuf.length() - 1, opts.charAt(mtIdx));
        } else {
            mtIdx = 0;
            kanaBuf.append(opts.charAt(0));
        }
        mtDigit = d;
        mtTime = now;
        requery();
    }

    private void cycleLastKana() {
        if (kanaBuf.length() == 0) return;
        char last = kanaBuf.charAt(kanaBuf.length() - 1);
        Character next = KANA_CYCLE.get(last);
        if (next != null) {
            kanaBuf.setCharAt(kanaBuf.length() - 1, next);
            requery();
        }
    }

    private void handleShortPound() {
        ImeConfig.Mode m = currentMode();
        // Classic Nokia behavior while composing a Latin T9 word:
        // # toggles the composing word's case in place (En -> en -> EN -> En) without committing.
        if (isComposing() && supportsCase(m)) {
            caseMode = caseMode == 1 ? 0 : caseMode == 0 ? 2 : 1;
            requery();
            broadcastState(inputActive, currentBadge());
            return;
        }
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) commitActiveIfComposing(ic);
        resetMultiTap();
        main.removeCallbacks(dropShiftRunnable);

        // Classic Nokia # cycle: within cased Latin/abc modes, cycle through
        // the remaining case states first, then advance to the next mode.
        if (supportsCase(m)) {
            caseVisitedMask |= (1 << caseMode);
            int nextCase = -1;
            if (caseMode == 1 && (caseVisitedMask & (1 << 0)) == 0) {
                nextCase = 0; // En/Abc -> en/abc (1 tap to disable auto-cap)
            } else if (caseMode == 0 && (caseVisitedMask & (1 << 1)) == 0) {
                nextCase = 1; // en/abc -> En/Abc
            } else if ((caseVisitedMask & (1 << 0)) == 0) {
                nextCase = 0; // EN/ABC (after typing) -> en/abc
            } else if ((caseVisitedMask & (1 << 1)) == 0) {
                nextCase = 1;
            } else if ((caseVisitedMask & (1 << 2)) == 0) {
                nextCase = 2; // -> EN/ABC (Caps Lock)
            }
            if (nextCase >= 0) {
                caseMode = nextCase;
                renderAll();
                broadcastState(inputActive, currentBadge());
                return;
            }
        }
        cycleNextMode();
    }

    private void cycleNextMode() {
        if (modes.isEmpty()) return;
        modeIndex = (modeIndex + 1) % modes.size();
        if (!passwordField) preferredMode = currentMode().id;
        caseVisitedMask = 0;
        if (!noAutoCapField && ImeConfig.autoCap(this)) {
            caseMode = shouldAutoCap() ? 1 : 0;
        } else {
            caseMode = 0;
        }
        resetComposing(false);
        preloadCurrentDict();
        renderAll();
        broadcastState(inputActive, currentBadge());
    }

    private void requery() {
        candidates.clear();
        sylPills = Collections.emptyList();
        candIndex = 0;
        ImeConfig.Mode m = currentMode();
        boolean learn = !noLearning && ImeConfig.learningEnabled(this);

        if ("zh".equals(m.id)) {
            String seq = digits.toString();
            if (!seq.isEmpty()) {
                if (pinyinEngine != null) {
                    PinyinEngine.Result res = pinyinEngine.query(seq, pinnedSyl, userFreq, learn);
                    sylPills = res.syllables;
                    candidates.addAll(res.candidates);
                }
                if (candidates.isEmpty()) {
                    candidates.add(new PinyinEngine.Candidate(seq, seq.length(), seq, 0));
                }
            }
        } else if ("ja".equals(m.id)) {
            String reading = kanaBuf.toString();
            if (!reading.isEmpty()) {
                candidates.add(new PinyinEngine.Candidate(reading, reading.length(), reading, 10000));
                T9WordDict dict = wordDicts.get("ja");
                if (dict != null) {
                    for (String w : dict.query(reading, userFreq, learn, 16)) {
                        if (!w.equals(reading)) {
                            candidates.add(new PinyinEngine.Candidate(w, reading.length(), reading, 5000));
                        }
                    }
                }
            }
        } else if (m.predictive) {
            String seq = digits.toString();
            if (!seq.isEmpty()) {
                T9WordDict dict = wordDicts.get(m.id);
                if (dict != null) {
                    for (String w : dict.query(seq, userFreq, learn, 18)) {
                        candidates.add(new PinyinEngine.Candidate(applyCase(w), seq.length(), seq, 1000));
                    }
                }
                // Always include raw digits as last fallback option
                candidates.add(new PinyinEngine.Candidate(seq, seq.length(), seq, 0));
            }
        }

        // Show composing preview directly in the editor
        InputConnection ic = getCurrentInputConnection();
        if (ic != null) syncComposingPreview(ic);
        renderAll();
    }

    private void syncComposingPreview(InputConnection ic) {
        if (!candidates.isEmpty()) {
            int idx = Math.max(0, Math.min(candIndex, candidates.size() - 1));
            ic.setComposingText(candidates.get(idx).text, 1);
        } else if (digits.length() > 0) {
            ic.setComposingText(digits.toString(), 1);
        } else if (kanaBuf.length() > 0) {
            ic.setComposingText(kanaBuf.toString(), 1);
        } else {
            ic.finishComposingText();
        }
    }

    private void commitSelectedCandidate(InputConnection ic, boolean appendSpace) {
        if (candidates.isEmpty()) {
            resetComposing(true);
            return;
        }
        PinyinEngine.Candidate chosen = candidates.get(Math.max(0, Math.min(candIndex, candidates.size() - 1)));
        String out = appendSpace ? chosen.text + " " : chosen.text;
        ic.commitText(out, 1);
        if (!noLearning && ImeConfig.learningEnabled(this) && userFreq != null && !chosen.text.matches("\\d+")) {
            userFreq.record(currentMode().id, chosen.text);
        }
        if ("zh".equals(currentMode().id) && chosen.consumedDigits > 0 && chosen.consumedDigits < digits.length()) {
            // Partial commit: keep remaining digits composing seamlessly!
            digits.delete(0, chosen.consumedDigits);
            pinnedSyl = null;
            focusSyllables = false;
            requery();
            return;
        }
        resetComposing(false);
        int prevCase = caseMode;
        if (caseMode == 2) {
            // Preserve Caps Lock across words until user toggles with #
        } else if (!noAutoCapField && ImeConfig.autoCap(this)) {
            caseMode = shouldAutoCap() ? 1 : 0;
        } else {
            caseMode = 0;
        }
        renderAll();
        if (caseMode != prevCase) broadcastState(inputActive, currentBadge());
    }

    private void commitActiveIfComposing(InputConnection ic) {
        if (isComposing()) commitSelectedCandidate(ic, false);
    }

    private void deleteLastComposing(InputConnection ic) {
        if ("ja".equals(currentMode().id) && kanaBuf.length() > 0) {
            kanaBuf.deleteCharAt(kanaBuf.length() - 1);
            mtDigit = -1;
            if (kanaBuf.length() == 0) resetComposing(true);
            else requery();
            return;
        }
        if (digits.length() > 0) {
            digits.deleteCharAt(digits.length() - 1);
            pinnedSyl = null;
            focusSyllables = false;
            if (digits.length() == 0) resetComposing(true);
            else requery();
        }
    }

    private boolean isComposing() {
        return digits.length() > 0 || kanaBuf.length() > 0;
    }

    private void resetComposing(boolean clearEditorComposing) {
        digits.setLength(0);
        kanaBuf.setLength(0);
        sylPills = Collections.emptyList();
        pinnedSyl = null;
        focusSyllables = false;
        sylIndex = 0;
        candidates.clear();
        candIndex = 0;
        resetMultiTap();
        if (clearEditorComposing) {
            InputConnection ic = getCurrentInputConnection();
            if (ic != null) ic.setComposingText("", 1);
        }
    }

    private void resetMultiTap() {
        mtDigit = -1;
        mtIdx = 0;
        punctIdx = -1;
    }

    private boolean deletePreviousCharacter(InputConnection ic) {
        CharSequence selected = ic.getSelectedText(0);
        if (selected != null && selected.length() > 0) {
            ic.commitText("", 1);
            return true;
        }
        CharSequence before = ic.getTextBeforeCursor(64, 0);
        if (before == null || before.length() == 0) return false;
        characters.setText(before.toString());
        characters.last();
        int boundary = characters.previous();
        characters.setText("");
        if (boundary == BreakIterator.DONE) return false;
        ic.deleteSurroundingText(before.length() - boundary, 0);
        return true;
    }

    private boolean shouldAutoCap() {
        if (noAutoCapField) return false;
        InputConnection ic = getCurrentInputConnection();
        if (ic == null) return true;
        CharSequence before = ic.getTextBeforeCursor(3, 0);
        if (before == null || before.length() == 0) return true;
        String s = before.toString();
        int i = s.length() - 1;
        while (i >= 0 && s.charAt(i) == ' ') i--;
        if (i < 0) return true;
        char c = s.charAt(i);
        return c == '.' || c == '?' || c == '!' || c == '\n';
    }

    private String applyCase(String word) {
        if (word.isEmpty()) return word;
        if (caseMode == 2) return word.toUpperCase(Locale.getDefault());
        if (caseMode == 1) return word.substring(0, 1).toUpperCase(Locale.getDefault()) + word.substring(1);
        return word;
    }

    // ==================== Symbol / Emoji Picker ====================

    private void openSymbolPicker() {
        overlay = 1;
        pickerTab = "zh".equals(currentMode().id) ? 0 : 1;
        pickerPage = 0;
        pickerCell = 0;
        renderAll();
    }

    private void switchPickerTab(int tab) {
        pickerTab = (tab + 3) % 3;
        pickerPage = 0;
        pickerCell = 0;
        renderAll();
    }

    private List<String> currentPickerItems() {
        if (pickerTab == 0) return SymbolEmojiData.PUNCT;
        if (pickerTab == 1) return SymbolEmojiData.SYMBOLS;
        return SymbolEmojiData.emojiWithRecent(this);
    }

    private boolean handlePickerKeyDown(int keyCode, KeyEvent event, InputConnection ic) {
        if (event.getRepeatCount() > 0 && keyCode != KeyEvent.KEYCODE_DPAD_LEFT
                && keyCode != KeyEvent.KEYCODE_DPAD_RIGHT && keyCode != KeyEvent.KEYCODE_DPAD_UP
                && keyCode != KeyEvent.KEYCODE_DPAD_DOWN) {
            return true;
        }
        List<String> items = currentPickerItems();
        int totalPages = Math.max(1, (items.size() + 8) / 9);
        int pageStart = pickerPage * 9;
        int pageCount = Math.min(9, items.size() - pageStart);

        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ENDCALL
                || keyCode == KeyEvent.KEYCODE_F2 || keyCode == KeyEvent.KEYCODE_SOFT_RIGHT) {
            overlay = 0;
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_STAR) {
            switchPickerTab(pickerTab + 1);
            vibrateTick();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_POUND) {
            longPoundHandled = true;
            switchPickerTab(pickerTab - 1);
            vibrateTick();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_0) {
            pickerPage = (pickerPage + 1) % totalPages;
            pickerCell = 0;
            renderAll();
            vibrateTick();
            return true;
        }
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
            int slot = keyCode - KeyEvent.KEYCODE_1;
            if (slot < pageCount) {
                insertPickerItem(items.get(pageStart + slot), ic);
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            if (pickerCell < pageCount) {
                insertPickerItem(items.get(pageStart + pickerCell), ic);
            }
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_LEFT) {
            if (pickerCell > 0) pickerCell--;
            else {
                pickerPage = (pickerPage + totalPages - 1) % totalPages;
                pickerCell = Math.min(8, items.size() - pickerPage * 9 - 1);
            }
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_RIGHT) {
            if (pickerCell + 1 < pageCount) pickerCell++;
            else {
                pickerPage = (pickerPage + 1) % totalPages;
                pickerCell = 0;
            }
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            if (pickerCell >= 3) pickerCell -= 3;
            else {
                pickerPage = (pickerPage + totalPages - 1) % totalPages;
                pickerCell = Math.min(pickerCell + 6, items.size() - pickerPage * 9 - 1);
            }
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            if (pickerCell + 3 < pageCount) pickerCell += 3;
            else {
                pickerPage = (pickerPage + 1) % totalPages;
                pickerCell = pickerCell % 3;
            }
            renderAll();
            return true;
        }
        return true;
    }

    private void insertPickerItem(String symbol, InputConnection ic) {
        ic.commitText(symbol, 1);
        if (pickerTab == 2) SymbolEmojiData.recordEmoji(this, symbol);
        vibrateTick();
        overlay = 0;
        renderAll();
    }

    // ==================== Quick Mode Picker (# long-press) ====================

    private void openModePicker() {
        if (numericOnly) return;
        overlay = 2;
        modePickerSel = modeIndex;
        renderAll();
    }

    private boolean handleModePickerKeyDown(int keyCode, KeyEvent event) {
        if (event.getRepeatCount() > 0) return true;
        if (keyCode == KeyEvent.KEYCODE_BACK || keyCode == KeyEvent.KEYCODE_ENDCALL || keyCode == KeyEvent.KEYCODE_POUND) {
            if (keyCode == KeyEvent.KEYCODE_POUND) longPoundHandled = true;
            overlay = 0;
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP) {
            modePickerSel = (modePickerSel + modes.size() - 1) % modes.size();
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_DOWN) {
            modePickerSel = (modePickerSel + 1) % modes.size();
            renderAll();
            return true;
        }
        if (keyCode == KeyEvent.KEYCODE_DPAD_CENTER || keyCode == KeyEvent.KEYCODE_ENTER) {
            applySelectedMode(modePickerSel);
            return true;
        }
        if (keyCode >= KeyEvent.KEYCODE_1 && keyCode <= KeyEvent.KEYCODE_9) {
            int slot = keyCode - KeyEvent.KEYCODE_1;
            if (slot < modes.size()) applySelectedMode(slot);
            return true;
        }
        return true;
    }

    private void applySelectedMode(int idx) {
        modeIndex = Math.max(0, Math.min(idx, modes.size() - 1));
        if (!passwordField && !numericOnly) preferredMode = currentMode().id;
        caseVisitedMask = 0;
        if (!noAutoCapField && ImeConfig.autoCap(this)) {
            caseMode = shouldAutoCap() ? 1 : 0;
        } else {
            caseMode = 0;
        }
        overlay = 0;
        resetComposing(false);
        preloadCurrentDict();
        renderAll();
        broadcastState(inputActive, currentBadge());
        vibrateTick();
    }

    // ==================== OrangeOS UI Rendering ====================

    private void renderAll() {
        if (binding == null) return;
        binding.modeBadge.setText(currentBadge());

        // Overlay panels
        binding.pickerPanel.setVisibility(overlay == 1 ? View.VISIBLE : View.GONE);
        binding.modePanel.setVisibility(overlay == 2 ? View.VISIBLE : View.GONE);
        if (overlay == 1) renderPicker();
        else if (overlay == 2) renderModePicker();

        // Row 1: Syllables / composing preview / hints
        boolean composing = isComposing();
        if (composing) {
            binding.hintText.setVisibility(View.GONE);
            binding.syllablesScroll.setVisibility(View.VISIBLE);
            binding.syllablesRow.removeAllViews();
            if (!sylPills.isEmpty()) {
                for (int i = 0; i < sylPills.size(); i++) {
                    String syl = sylPills.get(i);
                    boolean active = focusSyllables && i == sylIndex
                            || (!focusSyllables && syl.equals(pinnedSyl));
                    TextView pill = makePill(syl, active, 12.5f);
                    int idx = i;
                    pill.setOnClickListener(v -> {
                        sylIndex = idx;
                        pinnedSyl = syl;
                        focusSyllables = false;
                        requery();
                    });
                    binding.syllablesRow.addView(pill);
                }
            } else {
                String preview = kanaBuf.length() > 0 ? kanaBuf.toString() : digits.toString();
                binding.syllablesRow.addView(makePill(preview, false, 12.5f));
            }
        } else {
            binding.syllablesScroll.setVisibility(View.GONE);
            binding.hintText.setVisibility(View.VISIBLE);
        }

        // Row 2: Candidates bar
        if (composing && !candidates.isEmpty()) {
            binding.candidatesScroll.setVisibility(View.VISIBLE);
            binding.candidatesRow.removeAllViews();
            View activeView = null;
            for (int i = 0; i < candidates.size(); i++) {
                PinyinEngine.Candidate c = candidates.get(i);
                boolean active = !focusSyllables && i == candIndex;
                TextView pill = makePill(c.text, active, 15f);
                int idx = i;
                pill.setOnClickListener(v -> {
                    candIndex = idx;
                    InputConnection ic = getCurrentInputConnection();
                    if (ic != null) commitSelectedCandidate(ic, false);
                });
                binding.candidatesRow.addView(pill);
                if (active) activeView = pill;
            }
            View target = activeView;
            if (target != null) {
                binding.candidatesScroll.post(() -> {
                    int x = target.getLeft() - binding.candidatesScroll.getWidth() / 3;
                    binding.candidatesScroll.smoothScrollTo(Math.max(0, x), 0);
                });
            }
        } else {
            binding.candidatesScroll.setVisibility(View.GONE);
        }
    }

    private void renderPicker() {
        styleTab(binding.tabPunct, pickerTab == 0);
        styleTab(binding.tabSymbols, pickerTab == 1);
        styleTab(binding.tabEmoji, pickerTab == 2);
        List<String> items = currentPickerItems();
        int totalPages = Math.max(1, (items.size() + 8) / 9);
        pickerPage = Math.max(0, Math.min(pickerPage, totalPages - 1));
        binding.pickerPage.setText((pickerPage + 1) + "/" + totalPages);

        binding.pickerGrid.removeAllViews();
        int pageStart = pickerPage * 9;
        int margin = dp(2);
        for (int i = 0; i < 9; i++) {
            int idx = pageStart + i;
            String sym = idx < items.size() ? items.get(idx) : "";
            boolean sel = i == pickerCell;
            FrameLayout cell = new FrameLayout(this);
            GridLayout.LayoutParams lp = new GridLayout.LayoutParams(
                    GridLayout.spec(i / 3, 1f), GridLayout.spec(i % 3, 1f));
            lp.width = 0;
            lp.height = 0;
            lp.setMargins(margin, margin, margin, margin);
            cell.setBackgroundResource(sel ? R.drawable.ime_cell_selected : R.drawable.ime_pill_normal);

            if (!sym.isEmpty()) {
                TextView num = new TextView(this);
                num.setText(Integer.toString(i + 1));
                num.setTextSize(TypedValue.COMPLEX_UNIT_SP, 9.5f);
                num.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_muted));
                FrameLayout.LayoutParams numLp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.TOP | Gravity.START);
                numLp.setMargins(dp(4), dp(1), 0, 0);
                cell.addView(num, numLp);

                TextView glyph = new TextView(this);
                glyph.setText(sym);
                glyph.setTextSize(TypedValue.COMPLEX_UNIT_SP, pickerTab == 2 ? 17f : 16f);
                glyph.setTextColor(getColor(cc.jaxy.oos.common.R.color.keypad_primary));
                glyph.setGravity(Gravity.CENTER);
                cell.addView(glyph, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

                cell.setOnClickListener(v -> {
                    InputConnection ic = getCurrentInputConnection();
                    if (ic != null) insertPickerItem(sym, ic);
                });
            }
            binding.pickerGrid.addView(cell, lp);
        }
    }

    private void renderModePicker() {
        binding.modeList.removeAllViews();
        for (int i = 0; i < modes.size(); i++) {
            ImeConfig.Mode m = modes.get(i);
            boolean sel = i == modePickerSel;
            TextView row = new TextView(this);
            row.setText((i + 1) + "  " + m.label);
            row.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            row.setPadding(dp(8), dp(5), dp(8), dp(5));
            row.setTextColor(getColor(sel
                    ? cc.jaxy.oos.common.R.color.keypad_accent_text
                    : cc.jaxy.oos.common.R.color.keypad_primary));
            row.setBackgroundResource(sel ? R.drawable.ime_pill_active : 0);
            int idx = i;
            row.setOnClickListener(v -> applySelectedMode(idx));
            binding.modeList.addView(row);
        }
    }

    private void styleTab(TextView tab, boolean active) {
        tab.setBackgroundResource(active ? R.drawable.ime_pill_active : R.drawable.ime_pill_normal);
        tab.setTextColor(getColor(active
                ? cc.jaxy.oos.common.R.color.keypad_accent_text
                : cc.jaxy.oos.common.R.color.keypad_secondary));
    }

    private TextView makePill(String text, boolean active, float sp) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        tv.setTypeface(null, active ? Typeface.BOLD : Typeface.NORMAL);
        tv.setTextColor(getColor(active
                ? cc.jaxy.oos.common.R.color.keypad_accent_text
                : cc.jaxy.oos.common.R.color.keypad_primary));
        tv.setBackgroundResource(active ? R.drawable.ime_pill_active : R.drawable.ime_pill_normal);
        tv.setPadding(dp(8), dp(3), dp(8), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMarginEnd(dp(4));
        tv.setLayoutParams(lp);
        return tv;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private static Map<Character, Character> buildKanaCycle() {
        Map<Character, Character> m = new HashMap<>();
        String[][] cycles = {
                {"あ", "ぁ"}, {"い", "ぃ"}, {"う", "ぅ"}, {"え", "ぇ"}, {"お", "ぉ"},
                {"か", "が"}, {"き", "ぎ"}, {"く", "ぐ"}, {"け", "げ"}, {"こ", "ご"},
                {"さ", "ざ"}, {"し", "じ"}, {"す", "ず"}, {"せ", "ぜ"}, {"そ", "ぞ"},
                {"た", "だ"}, {"ち", "ぢ"}, {"つ", "っ", "づ"}, {"て", "で"}, {"と", "ど"},
                {"は", "ば", "ぱ"}, {"ひ", "び", "ぴ"}, {"ふ", "ぶ", "ぷ"}, {"へ", "べ", "ぺ"}, {"ほ", "ぼ", "ぽ"},
                {"や", "ゃ"}, {"ゆ", "ゅ"}, {"よ", "ょ"}
        };
        for (String[] c : cycles) {
            for (int i = 0; i < c.length; i++) {
                m.put(c[i].charAt(0), c[(i + 1) % c.length].charAt(0));
            }
        }
        return m;
    }
}
