package com.uc.jingting;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure logic: subtitle parsing, Baidu URL building, minimal JSON parsing.
 *  No Android dependencies so it can be unit-tested on a plain JVM. */
public final class Core {
    private Core() {}

    public static final class Cue {
        public long startMs, endMs;
        public String text;
        public String translation = "";
        public Cue(long s, long e, String t) { startMs = s; endMs = e; text = t; }
    }

    public static final class BaiduFile {
        public long fsId; public String path, name; public boolean isDir; public long size;
        public long mtime; // server_mtime, seconds; 0 = unknown
    }

    // ---------- subtitles ----------
    private static final Pattern SRT_TIME = Pattern.compile(
        "(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->\\s*(\\d+):(\\d{2}):(\\d{2})[,.](\\d{1,3})");
    private static final Pattern LRC_TIME = Pattern.compile("\\[(\\d+):(\\d{2})(?:[.:](\\d{1,3}))?\\]");

    public static List<Cue> parseSubtitles(String content) {
        if (content == null) return new ArrayList<>();
        String c = content.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n');
        if (SRT_TIME.matcher(c).find()) return parseSrtLike(c);
        return parseLrc(c);
    }

    private static long hms(String h, String m, String s, String ms) {
        long v = Long.parseLong(h) * 3600000 + Long.parseLong(m) * 60000 + Long.parseLong(s) * 1000;
        String f = (ms + "000").substring(0, 3);
        return v + Long.parseLong(f);
    }

    private static List<Cue> parseSrtLike(String c) {
        List<Cue> out = new ArrayList<>();
        String[] blocks = c.split("\n\\s*\n");
        for (String b : blocks) {
            Matcher m = SRT_TIME.matcher(b);
            if (!m.find()) continue;
            long start = hms(m.group(1), m.group(2), m.group(3), m.group(4));
            long end = hms(m.group(5), m.group(6), m.group(7), m.group(8));
            String rest = b.substring(m.end()).trim();
            rest = rest.replaceAll("<[^>]+>", "").replaceAll("\\s*\n\\s*", " ").trim();
            if (!rest.isEmpty()) out.add(new Cue(start, Math.max(end, start + 500), rest));
        }
        return out;
    }

    private static List<Cue> parseLrc(String c) {
        List<Cue> out = new ArrayList<>();
        for (String line : c.split("\n")) {
            Matcher m = LRC_TIME.matcher(line);
            List<Long> times = new ArrayList<>();
            int last = 0;
            while (m.find()) {
                long t = Long.parseLong(m.group(1)) * 60000 + Long.parseLong(m.group(2)) * 1000;
                if (m.group(3) != null) t += Long.parseLong((m.group(3) + "000").substring(0, 3));
                times.add(t); last = m.end();
            }
            if (times.isEmpty()) continue;
            String text = line.substring(last).trim();
            if (text.isEmpty()) continue;
            for (long t : times) out.add(new Cue(t, t + 4000, text));
        }
        out.sort((a, b) -> Long.compare(a.startMs, b.startMs));
        for (int i = 0; i + 1 < out.size(); i++)
            if (out.get(i).endMs > out.get(i + 1).startMs) out.get(i).endMs = out.get(i + 1).startMs;
        return out;
    }

    public static String cuesToSrt(List<Cue> cues) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < cues.size(); i++) {
            Cue q = cues.get(i);
            sb.append(i + 1).append('\n')
              .append(fmtSrt(q.startMs)).append(" --> ").append(fmtSrt(q.endMs)).append('\n')
              .append(q.text).append("\n\n");
        }
        return sb.toString();
    }

    private static String fmtSrt(long ms) {
        return String.format("%02d:%02d:%02d,%03d", ms / 3600000, ms / 60000 % 60, ms / 1000 % 60, ms % 1000);
    }

    public static String fmtClock(long ms) {
        long s = ms / 1000;
        return String.format("%d:%02d", s / 60, s % 60);
    }

    // ---------- minimal JSON ----------
    public static Object parseJson(String s) {
        int[] p = {0};
        Object v = readValue(s, p);
        return v;
    }
    private static void ws(String s, int[] p) { while (p[0] < s.length() && Character.isWhitespace(s.charAt(p[0]))) p[0]++; }
    private static Object readValue(String s, int[] p) {
        ws(s, p);
        if (p[0] >= s.length()) return null;
        char c = s.charAt(p[0]);
        if (c == '{') {
            p[0]++; Map<String, Object> m = new LinkedHashMap<>(); ws(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == '}') { p[0]++; return m; }
            while (true) {
                String k = readString(s, p); ws(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ':') p[0]++;
                m.put(k, readValue(s, p)); ws(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ',') { p[0]++; continue; }
                if (p[0] < s.length() && s.charAt(p[0]) == '}') p[0]++;
                return m;
            }
        }
        if (c == '[') {
            p[0]++; List<Object> l = new ArrayList<>(); ws(s, p);
            if (p[0] < s.length() && s.charAt(p[0]) == ']') { p[0]++; return l; }
            while (true) {
                l.add(readValue(s, p)); ws(s, p);
                if (p[0] < s.length() && s.charAt(p[0]) == ',') { p[0]++; continue; }
                if (p[0] < s.length() && s.charAt(p[0]) == ']') p[0]++;
                return l;
            }
        }
        if (c == '"') return readString(s, p);
        if (s.startsWith("true", p[0])) { p[0] += 4; return Boolean.TRUE; }
        if (s.startsWith("false", p[0])) { p[0] += 5; return Boolean.FALSE; }
        if (s.startsWith("null", p[0])) { p[0] += 4; return null; }
        int start = p[0];
        while (p[0] < s.length() && "-+0123456789.eE".indexOf(s.charAt(p[0])) >= 0) p[0]++;
        try { return Double.parseDouble(s.substring(start, p[0])); } catch (Exception e) { return null; }
    }
    private static String readString(String s, int[] p) {
        ws(s, p);
        StringBuilder sb = new StringBuilder();
        if (p[0] < s.length() && s.charAt(p[0]) == '"') p[0]++;
        while (p[0] < s.length()) {
            char c = s.charAt(p[0]++);
            if (c == '"') break;
            if (c == '\\' && p[0] < s.length()) {
                char e = s.charAt(p[0]++);
                switch (e) {
                    case 'n': sb.append('\n'); break;
                    case 't': sb.append('\t'); break;
                    case 'r': sb.append('\r'); break;
                    case 'u': sb.append((char) Integer.parseInt(s.substring(p[0], p[0] + 4), 16)); p[0] += 4; break;
                    default: sb.append(e);
                }
            } else sb.append(c);
        }
        return sb.toString();
    }
    @SuppressWarnings("unchecked")
    public static Map<String, Object> asMap(Object o) { return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<>(); }
    @SuppressWarnings("unchecked")
    public static List<Object> asList(Object o) { return o instanceof List ? (List<Object>) o : new ArrayList<>(); }
    public static String asStr(Object o) { return o == null ? "" : String.valueOf(o); }
    public static double asNum(Object o) { return o instanceof Number ? ((Number) o).doubleValue() : 0; }

    // ---------- v0.12: AI provider presets (domestic direct + Groq) ----------
    // v0.18 adds Alibaba Bailian (DashScope) and Zhipu GLM as domestic-direct
    // slots, plus SiliconFlow's free dedicated translation model.
    public static final String PRESET_SILICONFLOW = "siliconflow";
    public static final String PRESET_BAILIAN = "bailian";
    public static final String PRESET_ZHIPU = "zhipu";
    public static final String PRESET_GROQ = "groq";
    public static final String SILICONFLOW_BASE = "https://api.siliconflow.cn/v1";
    public static final String SILICONFLOW_TRANSCRIBE_MODEL = "FunAudioLLM/SenseVoiceSmall";
    /** Paid SiliconFlow ASR alternative (~¥0.0132/min); never a default. */
    public static final String SILICONFLOW_TRANSCRIBE_MODEL_PAID = "Qwen/Qwen3-ASR-1.7B";
    public static final String SILICONFLOW_CHAT_MODEL = "Qwen/Qwen3-8B";
    public static final String SILICONFLOW_CHAT_MODEL_ALT = "THUDM/GLM-4-9B-0414";
    /** Free dedicated translation model on SiliconFlow (fast; ~1000 RPM). */
    public static final String SILICONFLOW_CHAT_MODEL_TRANSLATE = "tencent/Hunyuan-MT-7B";
    public static final String GROQ_BASE = "https://api.groq.com/openai/v1";
    public static final String GROQ_TRANSCRIBE_MODEL = "whisper-large-v3-turbo";
    public static final String GROQ_TRANSCRIBE_MODEL_ALT = "whisper-large-v3";
    public static final String GROQ_CHAT_MODEL = "openai/gpt-oss-120b";
    public static final String GROQ_CHAT_MODEL_ALT = "openai/gpt-oss-20b";
    // Bailian chat goes through the OpenAI-compatible endpoint; ASR uses the
    // DashScope multimodal-generation endpoint with SSE (see below).
    public static final String BAILIAN_BASE = "https://dashscope.aliyuncs.com/compatible-mode/v1";
    public static final String BAILIAN_ASR_ENDPOINT =
        "https://dashscope.aliyuncs.com/api/v1/services/aigc/multimodal-generation/generation";
    /** Default Bailian ASR: sync Base64 upload, sentence+word timestamps, <=5 min. */
    public static final String BAILIAN_TRANSCRIBE_MODEL = "qwen-audio-3.1-asr-flash";
    /** Bailian ASR alternative via compatible-mode chat; no timestamps (estimated). */
    public static final String BAILIAN_TRANSCRIBE_MODEL_ALT = "qwen3-asr-flash";
    public static final String BAILIAN_CHAT_MODEL = "qwen-flash";
    public static final String BAILIAN_CHAT_MODEL_ALT = "qwen-turbo";
    // Zhipu GLM: OpenAI-compatible. Chat glm-4.7-flash is long-term free
    // (rate-limited by account tier); ASR glm-asr-2512 is PAID and capped at
    // 30s / 25MB per call, so Zhipu mainly solves translation, not whole-file
    // transcription. Keys look like {id}.{secret} (a dot in the middle).
    public static final String ZHIPU_BASE = "https://open.bigmodel.cn/api/paas/v4";
    public static final String ZHIPU_TRANSCRIBE_MODEL = "glm-asr-2512";
    public static final String ZHIPU_CHAT_MODEL = "glm-4.7-flash";
    public static final String ZHIPU_CHAT_MODEL_ALT = "glm-4-flash-250414";
    public static final long ZHIPU_ASR_MAX_MS = 30000;

    /** Transcription quick-choice models for a provider (empty = custom/unknown). */
    public static String[] providerTranscribeModels(String presetId) {
        if (PRESET_SILICONFLOW.equals(presetId))
            return new String[]{SILICONFLOW_TRANSCRIBE_MODEL, SILICONFLOW_TRANSCRIBE_MODEL_PAID};
        if (PRESET_BAILIAN.equals(presetId))
            return new String[]{BAILIAN_TRANSCRIBE_MODEL, BAILIAN_TRANSCRIBE_MODEL_ALT};
        if (PRESET_ZHIPU.equals(presetId))
            return new String[]{ZHIPU_TRANSCRIBE_MODEL};
        if (PRESET_GROQ.equals(presetId))
            return new String[]{GROQ_TRANSCRIBE_MODEL, GROQ_TRANSCRIBE_MODEL_ALT};
        return new String[0];
    }
    /** Chat quick-choice models for a provider (empty = custom/unknown). */
    public static String[] providerChatModels(String presetId) {
        if (PRESET_SILICONFLOW.equals(presetId))
            return new String[]{SILICONFLOW_CHAT_MODEL_TRANSLATE,
                SILICONFLOW_CHAT_MODEL, SILICONFLOW_CHAT_MODEL_ALT};
        if (PRESET_BAILIAN.equals(presetId))
            return new String[]{BAILIAN_CHAT_MODEL, BAILIAN_CHAT_MODEL_ALT};
        if (PRESET_ZHIPU.equals(presetId))
            return new String[]{ZHIPU_CHAT_MODEL, ZHIPU_CHAT_MODEL_ALT};
        if (PRESET_GROQ.equals(presetId))
            return new String[]{GROQ_CHAT_MODEL, GROQ_CHAT_MODEL_ALT};
        return new String[0];
    }

    /** {baseUrl, transcribeModel, chatModel} for a preset id, or null. Key is never part of a preset. */
    public static String[] aiPreset(String id) {
        if (PRESET_SILICONFLOW.equals(id))
            return new String[]{SILICONFLOW_BASE, SILICONFLOW_TRANSCRIBE_MODEL, SILICONFLOW_CHAT_MODEL};
        if (PRESET_BAILIAN.equals(id))
            return new String[]{BAILIAN_BASE, BAILIAN_TRANSCRIBE_MODEL, BAILIAN_CHAT_MODEL};
        if (PRESET_ZHIPU.equals(id))
            return new String[]{ZHIPU_BASE, ZHIPU_TRANSCRIBE_MODEL, ZHIPU_CHAT_MODEL};
        if (PRESET_GROQ.equals(id))
            return new String[]{GROQ_BASE, GROQ_TRANSCRIBE_MODEL, GROQ_CHAT_MODEL};
        return null;
    }
    public static boolean isGroqBase(String base) {
        return base != null && base.toLowerCase().contains("api.groq.com");
    }
    public static boolean isSiliconFlowBase(String base) {
        return base != null && base.toLowerCase().contains("siliconflow.cn");
    }
    public static boolean isBailianBase(String base) {
        if (base == null) return false;
        String b = base.toLowerCase();
        return b.contains("dashscope.aliyuncs.com") || b.contains("maas.aliyuncs.com");
    }
    public static boolean isZhipuBase(String base) {
        return base != null && base.toLowerCase().contains("open.bigmodel.cn");
    }
    /** Which preset a Base URL belongs to ("" when custom/unknown). */
    public static String presetIdForBase(String base) {
        if (isSiliconFlowBase(base)) return PRESET_SILICONFLOW;
        if (isBailianBase(base)) return PRESET_BAILIAN;
        if (isZhipuBase(base)) return PRESET_ZHIPU;
        if (isGroqBase(base)) return PRESET_GROQ;
        return "";
    }
    /** Zhipu keys look like {id}.{secret}: two long alnum parts, one dot. */
    public static boolean looksLikeZhipuKey(String key) {
        return key != null && key.trim().matches("[A-Za-z0-9]{16,}\\.[A-Za-z0-9]{16,}");
    }
    /** Free-tier nature of each provider, shown in settings. "" = custom. */
    public static String providerFreeNote(String id) {
        if (PRESET_SILICONFLOW.equals(id)) return "长期免费（免费模型有限流）";
        if (PRESET_BAILIAN.equals(id))
            return "新用户免费额度 90 天，到期/用完默认转按量付费（建议开「免费额度用完即停」）";
        if (PRESET_ZHIPU.equals(id))
            return "对话长期免费（有限流）；转录付费且单次≤30秒，主要解决翻译";
        if (PRESET_GROQ.equals(id)) return "长期免费（需科学上网）";
        return "";
    }
    /**
     * Hint when the filled Key clearly belongs to the other provider
     * (SiliconFlow keys start with sk-, Groq keys with gsk_). "" = looks fine.
     * Advisory only — never blocks saving.
     */
    public static String keyMismatchHint(String presetId, String key) {
        String k = key == null ? "" : key.trim();
        if (PRESET_SILICONFLOW.equals(presetId)) {
            if (k.isEmpty()) return "请填入硅基流动的 API Key（sk- 开头，在硅基流动控制台创建）";
            if (k.startsWith("gsk_")) return "当前 Key 是 gsk_ 开头，像是 Groq 的 Key；硅基流动要用 sk- 开头的 Key，请重新填写";
            if (!k.startsWith("sk-")) return "硅基流动 Key 一般是 sk- 开头，请确认填的是硅基流动的 Key";
        } else if (PRESET_BAILIAN.equals(presetId)) {
            if (k.isEmpty()) return "请填入阿里云百炼的 API Key（sk- 开头，在百炼控制台创建，地域选华北2·北京）";
            if (k.startsWith("sk-sp-") || k.startsWith("sk-ws-"))
                return "当前 Key 是订阅套餐 Key（sk-sp-/sk-ws- 开头），不能用于百炼按量 API；"
                    + "请在百炼控制台创建普通 sk- 开头的 API Key（华北2·北京）";
            if (k.startsWith("gsk_")) return "当前 Key 是 gsk_ 开头，像是 Groq 的 Key；阿里云百炼要用 sk- 开头的 Key，请重新填写";
            if (!k.startsWith("sk-")) return "阿里云百炼 Key 一般是 sk- 开头，请确认填的是百炼的 Key（华北2·北京）";
        } else if (PRESET_ZHIPU.equals(presetId)) {
            if (k.isEmpty()) return "请填入智谱 GLM 的 API Key（格式为 id.secret、中间有点，"
                + "在智谱开放平台控制台创建，需 +86 手机号注册并实名）";
            if (k.startsWith("sk-") || k.startsWith("gsk_"))
                return "当前 Key 像是硅基流动/百炼（sk-）或 Groq（gsk_）的 Key；"
                    + "智谱 GLM 的 Key 格式为 id.secret（中间有点），请重新填写";
            if (!k.contains("."))
                return "智谱 GLM 的 Key 一般是 id.secret 格式（中间有点），请确认填的是智谱的完整 Key";
        } else if (PRESET_GROQ.equals(presetId)) {
            if (k.isEmpty()) return "请填入 Groq 的 API Key（gsk_ 开头）";
            if (k.startsWith("sk-")) return "当前 Key 是 sk- 开头，像是硅基流动等其他服务的 Key；Groq 要用 gsk_ 开头的 Key，请重新填写";
            if (!k.startsWith("gsk_")) return "Groq Key 一般是 gsk_ 开头，请确认填的是 Groq 的 Key";
        }
        return "";
    }
    // ---------- v0.17: per-provider AI config slots (seamless switching) ----------
    // Each provider keeps its own full config {baseUrl, apiKey, transcribeModel,
    // chatModel} in its own slot; the active provider's config is mirrored into
    // the legacy ai_base/ai_key/ai_model/ai_chat_model keys every AI call reads.
    // Switching providers therefore never carries one provider's Key to the other.
    public static final String PRESET_CUSTOM = "custom";
    public static final String[] AI_PROVIDER_IDS =
        {PRESET_SILICONFLOW, PRESET_BAILIAN, PRESET_ZHIPU, PRESET_GROQ, PRESET_CUSTOM};
    private static final String[] AI_SLOT_FIELDS = {"base", "key", "model", "chat_model"};

    public static String providerDisplayName(String id) {
        if (PRESET_SILICONFLOW.equals(id)) return "硅基流动";
        if (PRESET_BAILIAN.equals(id)) return "阿里云百炼";
        if (PRESET_ZHIPU.equals(id)) return "智谱GLM";
        if (PRESET_GROQ.equals(id)) return "Groq";
        return "自定义服务商";
    }
    /** First other named provider (legacy helper), "" for custom/unknown. */
    public static String otherProviderId(String id) {
        if (PRESET_SILICONFLOW.equals(id)) return PRESET_BAILIAN;
        if (PRESET_BAILIAN.equals(id)) return PRESET_SILICONFLOW;
        if (PRESET_ZHIPU.equals(id)) return PRESET_SILICONFLOW;
        if (PRESET_GROQ.equals(id)) return PRESET_SILICONFLOW;
        return "";
    }
    /** Named providers other than currentId that already have a Key saved. */
    public static List<String> configuredOtherProviders(String currentId,
                                                        Map<String, String> prefsMap) {
        List<String> out = new ArrayList<>();
        if (prefsMap == null) return out;
        for (String id : AI_PROVIDER_IDS) {
            if (PRESET_CUSTOM.equals(id) || id.equals(currentId)) continue;
            if (aiProviderConfigured(prefsMap, id)) out.add(id);
        }
        return out;
    }
    /**
     * Which slot a config belongs to: Base URL domain first, then Key prefix
     * (gsk_ = Groq, sk- = SiliconFlow), otherwise the custom slot.
     */
    public static String providerIdForConfig(String base, String key) {
        String byBase = presetIdForBase(base);
        if (!byBase.isEmpty()) return byBase;
        String k = key == null ? "" : key.trim();
        if (k.startsWith("gsk_")) return PRESET_GROQ;
        if (k.startsWith("sk-")) return PRESET_SILICONFLOW;
        if (looksLikeZhipuKey(k)) return PRESET_ZHIPU;
        return PRESET_CUSTOM;
    }
    /** Default {baseUrl, apiKey, transcribeModel, chatModel} for a slot. Key always empty. */
    public static String[] defaultProviderConfig(String id) {
        String[] preset = aiPreset(id);
        if (preset != null) return new String[]{preset[0], "", preset[1], preset[2]};
        return new String[]{"https://api.openai.com/v1", "", "whisper-1", "gpt-4o-mini"};
    }
    public static String aiSlotPrefKey(String id, String field) {
        return "ai_slot_" + id + "_" + field;
    }
    private static String mapVal(Map<String, String> p, String key) {
        String v = p == null ? null : p.get(key);
        return v == null ? "" : v;
    }
    /** Load a provider slot, filling any missing field with that provider's defaults. */
    public static String[] loadAiSlot(Map<String, String> p, String id) {
        String[] def = defaultProviderConfig(id);
        String[] out = new String[4];
        for (int i = 0; i < 4; i++) {
            String v = mapVal(p, aiSlotPrefKey(id, AI_SLOT_FIELDS[i])).trim();
            out[i] = v.isEmpty() && i != 1 ? def[i] : v;
        }
        return out;
    }
    /** Store a full config into a provider slot (trimmed). */
    public static void stashAiSlot(Map<String, String> p, String id, String[] config) {
        for (int i = 0; i < 4; i++)
            p.put(aiSlotPrefKey(id, AI_SLOT_FIELDS[i]),
                config == null || config[i] == null ? "" : config[i].trim());
    }
    /** True when the provider slot holds a non-empty Key. */
    public static boolean aiProviderConfigured(Map<String, String> p, String id) {
        return !mapVal(p, aiSlotPrefKey(id, "key")).trim().isEmpty();
    }
    public static String activeAiProvider(Map<String, String> p) {
        String id = mapVal(p, "ai_active_provider").trim();
        for (String known : AI_PROVIDER_IDS) if (known.equals(id)) return id;
        return "";
    }
    /** Make a slot the active config: record it and mirror it into the legacy keys. */
    public static void activateAiSlot(Map<String, String> p, String id, String[] config) {
        stashAiSlot(p, id, config);
        p.put("ai_active_provider", id);
        String[] c = loadAiSlot(p, id);
        p.put("ai_base", c[0]); p.put("ai_key", c[1]);
        p.put("ai_model", c[2]); p.put("ai_chat_model", c[3]);
    }
    /**
     * One-time migration from the old single config: classify the legacy
     * ai_base/ai_key/ai_model/ai_chat_model into its provider slot and mark it
     * active, keeping the legacy mirror (and the existing Key) untouched.
     * Idempotent; returns the active provider id.
     */
    public static String migrateAiSlots(Map<String, String> p) {
        String active = activeAiProvider(p);
        String[] legacy = {mapVal(p, "ai_base"), mapVal(p, "ai_key"),
            mapVal(p, "ai_model"), mapVal(p, "ai_chat_model")};
        if (active.isEmpty()) {
            active = providerIdForConfig(legacy[0], legacy[1]);
            if (!aiProviderConfigured(p, active)
                    && mapVal(p, aiSlotPrefKey(active, "base")).trim().isEmpty())
                stashAiSlot(p, active, legacy);
            p.put("ai_active_provider", active);
        } else if (mapVal(p, aiSlotPrefKey(active, "base")).trim().isEmpty()
                && !aiProviderConfigured(p, active)) {
            stashAiSlot(p, active, legacy);
        }
        return active;
    }

    /** Readable network-failure message; Groq gets the mainland-direct hint. */
    public static String aiNetworkErrorMessage(String base, String detail) {
        String d = detail == null ? "" : detail.trim();
        String suffix = d.isEmpty() ? "" : "（" + d + "）";
        if (isGroqBase(base))
            return "连不上 Groq 接口" + suffix + "。Groq 在中国大陆网络可能无法直连，"
                + "可在「设置」切换硅基流动、阿里云百炼或智谱GLM（国内直连）并填入它的 Key";
        if (isBailianBase(base))
            return "连不上阿里云百炼接口" + suffix + "，请检查手机网络后重试"
                + "（百炼国内直连；并确认 Key 的地域是华北2·北京）";
        if (isZhipuBase(base))
            return "连不上智谱GLM接口" + suffix + "，请检查手机网络后重试（智谱国内直连）";
        if (isSiliconFlowBase(base))
            return "连不上硅基流动接口" + suffix + "，请检查手机网络后重试";
        return "连不上 AI 接口" + suffix + "，请检查网络和设置里的 Base URL 后重试";
    }
    /**
     * Network-failure message plus, when the other provider already has a Key
     * saved, a hint that switching to it in settings may work. Hint only —
     * the app never switches providers automatically.
     */
    public static String aiNetworkErrorMessage(String base, String detail,
                                               Map<String, String> prefsMap) {
        String msg = aiNetworkErrorMessage(base, detail);
        List<String> others = configuredOtherProviders(providerIdForConfig(base, ""), prefsMap);
        if (others.size() == 1)
            msg += "。另一家「" + providerDisplayName(others.get(0))
                + "」已保存 Key，可在「设置」切换到它保存设置后重试（不会自动切换）";
        else if (others.size() > 1) {
            StringBuilder names = new StringBuilder();
            for (String id : others) names.append("「").append(providerDisplayName(id)).append("」");
            msg += "。其他已配置服务商" + names
                + "已保存 Key，可在「设置」切换到其中一家保存设置后重试（不会自动切换）";
        }
        return msg;
    }
    /** Readable result of the settings "测试连接" probe (GET {base}/models). */
    public static String aiTestResultMessage(int httpCode, String base) {
        if (httpCode >= 200 && httpCode < 300)
            return "连接成功：接口可达、Key 有效，可以保存设置后使用";
        if (httpCode == 401 || httpCode == 403)
            return "连接失败（HTTP " + httpCode + "）：Key 无效或与服务商不匹配"
                + (isSiliconFlowBase(base) ? "，硅基流动 Key 应为 sk- 开头"
                    : isBailianBase(base) ? "，百炼 Key 应为 sk- 开头且地域为华北2（北京），"
                        + "订阅套餐 Key（sk-sp-/sk-ws-）不能用于按量 API"
                    : isZhipuBase(base) ? "，智谱 Key 应为 id.secret 格式（中间有点），"
                        + "并确认已实名认证"
                    : isGroqBase(base) ? "，Groq Key 应为 gsk_ 开头" : "")
                + "，请检查后重试";
        if (httpCode == 404) {
            if (isZhipuBase(base))
                return "连接失败（HTTP 404）：智谱可能不支持 /models 探测接口，"
                    + "若 Base URL（" + ZHIPU_BASE + "）和 Key 无误，可直接保存设置后试一次翻译验证";
            return "连接失败（HTTP 404）：Base URL 可能不对，请核对（如硅基流动 "
                + SILICONFLOW_BASE + "、阿里云百炼 " + BAILIAN_BASE
                + "、智谱GLM " + ZHIPU_BASE + "）";
        }
        if (httpCode == 429)
            return "接口可达但被限流（HTTP 429）：Key 大概率有效，免费模型有速率限制，稍后再试";
        return "连接失败（HTTP " + httpCode + "），请检查 Base URL 和 Key 后重试";
    }

    // ---------- AI transcription ----------
    public static final class TranscriptionResult {
        public List<Cue> cues = new ArrayList<>();
        /** True when the API returned text without segment timestamps and times were estimated. */
        public boolean estimatedTimeline = false;
        /** Full cleaned transcript text (for the optional LLM punctuation pass). */
        public String rawText = "";
        /** True when the transcript has almost no sentence punctuation. */
        public boolean needsPunctuation = false;
        /** Provider error text when the response carried one (cues may be empty). */
        public String error = "";
    }
    /** Strip SenseVoice-style special tokens (<|en|>, <|Speech|>, ...) and tidy spaces. */
    public static String cleanTranscriptionText(String text) {
        if (text == null) return "";
        String t = text.replaceAll("<\\|[^|>]*\\|>", " ");
        t = t.replaceAll("\\s+", " ").trim();
        t = t.replaceAll("\\s+([,.!?;:])", "$1");
        return t;
    }
    /**
     * v0.22: true for ASR garbage segments that must never become cues:
     * pure punctuation ("。"), music/noise misheard as a stray non-English
     * character ("で。"), or text with no Latin letters at all. A cue with
     * real English words (even one word, "I.") or a bare number ("365")
     * is kept.
     */
    public static boolean isGarbageCueText(String text) {
        if (text == null) return true;
        String t = cleanTranscriptionText(text);
        if (t.isEmpty()) return true;
        int latin = 0, digits = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
            else if (c >= '0' && c <= '9') digits++;
        }
        if (latin > 0) return false;
        // no English letters: keep only a bare number, drop the rest
        return digits < 2;
    }
    /** Copy of cues with garbage segments (see isGarbageCueText) removed. */
    public static List<Cue> filterGarbageCues(List<Cue> cues) {
        List<Cue> out = new ArrayList<>();
        if (cues == null) return out;
        for (Cue q : cues)
            if (q != null && !isGarbageCueText(q.text)) out.add(q);
        return out;
    }
    /**
     * v0.24: single filler words ASR hallucinates from non-speech sounds
     * (footsteps -> "Yeah.", phone ring -> "The.", door/music -> "I.").
     * A real dialogue "Yeah." must survive, so a filler cue is only dropped
     * when context says it is not speech: it is isolated from neighbouring
     * cues by a long gap, or it repeats identically in a row away from real
     * dialogue, or its duration is implausibly short for a spoken word.
     * Applied to transcription output only, never to imported subtitles.
     */
    private static final java.util.Set<String> HALLUCINATION_FILLERS =
        new java.util.HashSet<>(java.util.Arrays.asList(
            "yeah", "yes", "no", "ok", "okay", "hi", "hello", "the", "i", "a",
            "an", "uh", "um", "oh", "well", "so", "right", "hmm", "hey", "wow"));
    /**
     * v0.28: words that can never be a standalone sentence ("The." from
     * intro music). Dropped anywhere in transcription output and never
     * sent to the translator: a meaningless first cue made the model
     * skip/merge it and shift every following translation up by one
     * (englishpod_B0001pr: "The." carried the "Hello, English learners…"
     * translation, and so on down the list).
     */
    private static final java.util.Set<String> FRAGMENT_WORDS =
        new java.util.HashSet<>(java.util.Arrays.asList("the", "a", "an"));
    /** True for a lone article fragment cue ("The." / "A."). */
    public static boolean isFragmentCue(Cue q) {
        return q != null && FRAGMENT_WORDS.contains(cueWordKey(q.text));
    }
    /** Greetings that plausibly open/close a real lesson; never edge-dropped. */
    private static boolean isGreetingCue(Cue q) {
        String k = cueWordKey(q == null ? "" : q.text);
        return k.equals("hello") || k.equals("hi") || k.equals("hey");
    }
    /** Lowercase letters-only form of a cue ("Yeah." -> "yeah"). */
    public static String cueWordKey(String text) {
        if (text == null) return "";
        return cleanTranscriptionText(text).toLowerCase(java.util.Locale.US)
            .replaceAll("[^a-z']", " ").trim().replaceAll("\\s+", " ");
    }
    public static boolean isHallucinationFillerCue(Cue q) {
        if (q == null) return false;
        String key = cueWordKey(q.text);
        if (key.isEmpty()) return false;
        // resegmentation may merge repeats into one cue ("Yeah. Yeah.")
        String[] words = key.split(" ");
        if (words.length > 3) return false;
        for (String w : words) if (!HALLUCINATION_FILLERS.contains(w)) return false;
        return true;
    }
    /**
     * Drop likely non-speech hallucination cues from transcription output.
     * A filler word cue is dropped when ANY of these hold:
     *  - duration < 150ms (too short to be a spoken word; v0.29 relaxed
     *    from 250ms so fast short answers survive), or
     *  - isolated: >3.5s gap (v0.29, was 2.5s: phone-dialogue pauses) to both neighbours (or file edge + >2.5s to
     *    the only neighbour), i.e. a sound effect before/after dialogue, or
     *  - part of a cluster of >=2 filler cues isolated
     *    from non-filler dialogue by >1.5s on both sides (footsteps
     *    "Yeah. Yeah. I."), or
     *  - speech-rate impossible: <=2 words stretched over >6s (v0.29).
     * Filler cues adjacent to real dialogue (gap <=1.5s) are kept, EXCEPT
     * (v0.28, intro/outro music tight against the first real sentence):
     *  - a lone article fragment ("The.") anywhere, or
     *  - a filler cue at the very start/end of the file (or a run of them)
     *    directly before/after a real sentence of >=4 words — greetings
     *    (Hello/Hi/Hey) and closing Okay/Right are kept.
     */
    public static List<Cue> filterHallucinationCues(List<Cue> cues) {
        List<Cue> in = cues == null ? new ArrayList<>() : cues;
        List<Cue> out = new ArrayList<>();
        int n = in.size();
        for (int i = 0; i < n; i++) {
            Cue q = in.get(i);
            if (q == null) continue;
            if (!isHallucinationFillerCue(q)) { out.add(q); continue; }
            long dur = Math.max(0, q.endMs - q.startMs);
            long gapPrev = i > 0 ? q.startMs - in.get(i - 1).endMs : Long.MAX_VALUE;
            long gapNext = i + 1 < n ? in.get(i + 1).startMs - q.endMs : Long.MAX_VALUE;
            // cluster of consecutive filler cues containing i (footsteps
            // hallucinate "Yeah. Yeah. I." as one non-speech cluster)
            int runStart = i, runEnd = i;
            while (runStart > 0 && isHallucinationFillerCue(in.get(runStart - 1))) runStart--;
            while (runEnd + 1 < n && isHallucinationFillerCue(in.get(runEnd + 1))) runEnd++;
            long runGapPrev = runStart > 0
                ? in.get(runStart).startMs - in.get(runStart - 1).endMs : Long.MAX_VALUE;
            long runGapNext = runEnd + 1 < n
                ? in.get(runEnd + 1).startMs - in.get(runEnd).endMs : Long.MAX_VALUE;
            // v0.28 edge rules: intro music hallucinates a filler cue
            // tight against the first real sentence (gap rules miss it).
            boolean edgeRun = runStart == 0 || runEnd == n - 1;
            Cue neighbour = runStart == 0
                ? (runEnd + 1 < n ? in.get(runEnd + 1) : null)
                : (runStart > 0 ? in.get(runStart - 1) : null);
            boolean longNeighbour = neighbour != null
                && !isHallucinationFillerCue(neighbour)
                && wordCount(neighbour.text) >= 4;
            String key = cueWordKey(q.text);
            boolean closingWord = key.equals("ok") || key.equals("okay")
                || key.equals("right");
            boolean edgeDrop = edgeRun && longNeighbour && !isGreetingCue(q)
                && !(runEnd == n - 1 && runStart != 0 && closingWord);
            boolean drop = isFragmentCue(q)
                || edgeDrop
                || dur < 150
                || (gapPrev > 3500 && gapNext > 3500)
                || (runEnd > runStart && runGapPrev > 1500 && runGapNext > 1500)
                || dur > 6000;
            if (!drop) out.add(q);
        }
        // never filter a transcript down to nothing
        return out.isEmpty() && !in.isEmpty() ? new ArrayList<>(in) : out;
    }
    /** Garbage + hallucination filtering for ASR output (offline/cloud). */
    public static List<Cue> filterTranscriptionCues(List<Cue> cues) {
        return filterHallucinationCues(filterGarbageCues(cues));
    }
    /**
     * v0.24 seek target for tapping a cue: clamp into [0, duration-300ms]
     * so a cue at/after the end still lands playable; unknown duration
     * (<=0, still buffering) only clamps the lower bound.
     */
    /** v0.36: ms a generated cue starts before its first token/word.
     *  Raised 150->350: token times sit after the true onset and
     *  SEEK_CLOSEST can land late, so tapping a cue played the next
     *  sentence (B0004pr). Lead only into the silence gap. */
    public static final long CUE_LEAD_IN_MS = 350;
    /** Seek lead for tapping a cue (existing subtitles benefit too,
     *  no regeneration needed). */
    public static final long CUE_SEEK_LEAD_MS = 350;
    public static long cueSeekTargetMs(long cueStartMs, long durationMs) {
        return cueSeekTargetMs(cueStartMs, -1, durationMs);
    }
    /**
     * v0.36 tap-a-cue seek target: start minus lead-in, clamped after
     * the previous cue's end so the previous sentence tail is never
     * replayed, and into [0, duration-300ms].
     */
    public static long cueSeekTargetMs(long cueStartMs, long prevEndMs,
                                       long durationMs) {
        long start = Math.max(0, cueStartMs);
        long t = Math.max(0, start - CUE_SEEK_LEAD_MS);
        if (prevEndMs >= 0 && prevEndMs < start) t = Math.max(t, prevEndMs);
        else if (prevEndMs >= start) t = start; // overlap: no lead room
        if (durationMs > 300) t = Math.min(t, durationMs - 300);
        return Math.max(0, t);
    }
    /**
     * v0.36 landing check: after elapsedMs of playback the position
     * should be near target+elapsed; more than ~600ms late (or far
     * early) means the seek landed wrong / was ignored -> re-seek.
     */
    public static boolean seekLandingOk(long posMs, long targetMs,
                                        long elapsedMs) {
        long expected = targetMs + Math.max(0, elapsedMs);
        return posMs >= targetMs - 800 && posMs <= expected + 600;
    }

    // ---------- v0.37 exact MP3 seek index ----------
    /**
     * Root cause of tap-a-cue playing the next sentence (v0.36 lead-in
     * did not help, auto-play highlight was correct): cue times and the
     * tap index were right, but MediaPlayer seekTo maps time->byte by
     * Xing TOC / bitrate estimate. For VBR MP3 that mapping can land
     * seconds late while getCurrentPosition still reports the requested
     * time, so landing checks pass. Exact seek needs a scanned
     * time->byte index (same conclusion as ExoPlayer FLAG_ENABLE_INDEX_SEEKING):
     * parse every MP3 frame header, accumulate samples, and restart
     * playback at the exact byte offset of the frame at/before target.
     */
    public static final class Mp3Index {
        public final long[] offsets;   // byte offset of each frame
        public final long[] timesMs;   // start time of each frame
        public final long durationMs;
        Mp3Index(long[] o, long[] t, long d) { offsets = o; timesMs = t; durationMs = d; }
        public int frameCount() { return offsets.length; }
        /** Last frame starting at or before ms (0 if ms before first). */
        public int frameForTime(long ms) {
            int lo = 0, hi = timesMs.length - 1, ans = 0;
            while (lo <= hi) {
                int mid = (lo + hi) >>> 1;
                if (timesMs[mid] <= ms) { ans = mid; lo = mid + 1; }
                else hi = mid - 1;
            }
            return ans;
        }
    }
    private static final int[][] MP3_BITRATES = {
        // MPEG1 L1, L2, L3
        {0,32,64,96,128,160,192,224,256,288,320,352,384,416,448},
        {0,32,48,56,64,80,96,112,128,160,192,224,256,320,384},
        {0,32,40,48,56,64,80,96,112,128,160,192,224,256,320},
        // MPEG2/2.5 L1, L2/L3
        {0,32,48,56,64,80,96,112,128,144,160,176,192,224,256},
        {0,8,16,24,32,40,48,56,64,80,96,112,128,144,160},
    };
    private static final int[][] MP3_RATES = {
        {44100,48000,32000}, {22050,24000,16000}, {11025,12000,8000},
    };
    /** Parse one frame header at pos; returns {frameLen, samples, rate}
     *  or null if not a valid MPEG audio frame header. */
    static int[] mp3FrameHeader(byte[] d, int pos) {
        if (pos + 4 > d.length) return null;
        int h = ((d[pos] & 0xFF) << 24) | ((d[pos+1] & 0xFF) << 16)
              | ((d[pos+2] & 0xFF) << 8) | (d[pos+3] & 0xFF);
        if ((h >>> 21) != 0x7FF) return null;            // sync
        int verBits = (h >>> 19) & 3;                    // 3=V1 2=V2 0=V2.5
        if (verBits == 1) return null;
        int layerBits = (h >>> 17) & 3;                  // 3=L1 2=L2 1=L3
        if (layerBits == 0) return null;
        int layer = 4 - layerBits;                       // 1,2,3
        int brIdx = (h >>> 12) & 15, rateIdx = (h >>> 10) & 3;
        if (brIdx == 0 || brIdx == 15 || rateIdx == 3) return null;
        int padding = (h >>> 9) & 1;
        int ver = verBits == 3 ? 0 : verBits == 2 ? 1 : 2;
        int table = ver == 0 ? layer - 1 : layer == 1 ? 3 : 4;
        int bitrate = MP3_BITRATES[table][brIdx] * 1000;
        int rate = MP3_RATES[ver][rateIdx];
        int samples, frameLen;
        if (layer == 1) {
            samples = 384;
            frameLen = (12 * bitrate / rate + padding) * 4;
        } else if (layer == 2) {
            samples = 1152;
            frameLen = 144 * bitrate / rate + padding;
        } else {
            samples = ver == 0 ? 1152 : 576;
            frameLen = (ver == 0 ? 144 : 72) * bitrate / rate + padding;
        }
        if (frameLen < 4) return null;
        return new int[]{frameLen, samples, rate};
    }
    /**
     * Scan MP3 bytes into a frame index, or null if too few valid
     * frames. Skips ID3v2, resyncs past garbage by requiring the next
     * frame header to also parse (avoids false sync inside audio data).
     */
    public static Mp3Index buildMp3Index(byte[] d) {
        if (d == null || d.length < 1024) return null;
        int pos = 0;
        if (d.length > 10 && d[0] == 'I' && d[1] == 'D' && d[2] == '3') {
            int size = ((d[6] & 0x7F) << 21) | ((d[7] & 0x7F) << 14)
                     | ((d[8] & 0x7F) << 7) | (d[9] & 0x7F);
            pos = 10 + size + ((d[5] & 0x10) != 0 ? 10 : 0); // footer flag
        }
        List<Long> offs = new ArrayList<>(), times = new ArrayList<>();
        long samplesTotal = 0;
        int rate = 0, misses = 0;
        while (pos + 4 <= d.length) {
            int[] fh = mp3FrameHeader(d, pos);
            if (fh == null || pos + fh[0] > d.length) {
                // resync: scan forward for a header whose successor parses
                int found = -1;
                for (int i = pos + 1; i + 4 <= d.length && i < pos + 65536; i++) {
                    int[] c = mp3FrameHeader(d, i);
                    if (c != null && i + c[0] + 4 <= d.length
                            && mp3FrameHeader(d, i + c[0]) != null) { found = i; break; }
                }
                if (found < 0 || ++misses > 64) break;
                pos = found;
                continue;
            }
            if (rate == 0) rate = fh[2];
            offs.add((long) pos);
            times.add(rate > 0 ? samplesTotal * 1000L / rate : 0);
            samplesTotal += fh[1];
            pos += fh[0];
        }
        if (offs.size() < 50 || rate <= 0) return null;
        long[] o = new long[offs.size()], t = new long[times.size()];
        for (int i = 0; i < o.length; i++) { o[i] = offs.get(i); t[i] = times.get(i); }
        return new Mp3Index(o, t, samplesTotal * 1000L / rate);
    }
    public static boolean isMp3Name(String name) {
        return name != null && name.toLowerCase().endsWith(".mp3");
    }

    /** True when a cue is worth sending to the translator (has English).
     *  v0.28: article fragments ("The.") are never sent — the model
     *  skipping/merging one shifted the whole batch's translations. */
    public static boolean cueNeedsTranslation(Cue q) {
        return q != null && !isGarbageCueText(q.text) && !isFragmentCue(q)
            && (q.translation == null || q.translation.trim().isEmpty());
    }
    /**
     * Split plain transcription text into sentences on . ! ? and CJK
     * punctuation / newlines, keeping the punctuation. Decimals (3.5) and
     * common abbreviations (Mr. Dr. e.g.) do not split.
     */
    public static List<String> splitSentences(String text) {
        List<String> out = new ArrayList<>();
        String t = cleanTranscriptionText(text == null ? "" : text.replace('\n', ' '));
        if (t.isEmpty()) return out;
        StringBuilder cur = new StringBuilder();
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            cur.append(c);
            boolean ender = c == '!' || c == '?' || c == '。' || c == '！' || c == '？' || c == '…';
            if (c == '.') {
                char prev = i > 0 ? t.charAt(i - 1) : ' ';
                char next = i + 1 < t.length() ? t.charAt(i + 1) : ' ';
                boolean decimal = Character.isDigit(prev) && Character.isDigit(next);
                String soFar = cur.toString().toLowerCase();
                String lastTok = soFar.substring(soFar.lastIndexOf(' ') + 1);
                boolean abbrev = lastTok.equals("mr.") || lastTok.equals("mrs.")
                    || lastTok.equals("ms.") || lastTok.equals("dr.") || lastTok.equals("prof.")
                    || lastTok.equals("sr.") || lastTok.equals("jr.") || lastTok.equals("vs.")
                    || lastTok.equals("etc.") || lastTok.equals("approx.") || lastTok.equals("dept.")
                    || soFar.endsWith(" e.g.") || soFar.endsWith(" i.e.")
                    || soFar.endsWith(" u.s.") || soFar.endsWith(" u.k.") || soFar.endsWith(" a.m.")
                    || soFar.endsWith(" p.m.")
                    // single-letter initial, e.g. "J. K. Rowling"
                    || (i >= 1 && Character.isUpperCase(t.charAt(i - 1))
                        && (i < 2 || t.charAt(i - 2) == ' '));
                // only split on '.' at a word boundary (space/end after it)
                ender = !decimal && !abbrev && (next == ' ' || i + 1 >= t.length());
            }
            if (ender) {
                // absorb closing quotes/brackets and repeated enders ("Really?!")
                while (i + 1 < t.length() && "\"'”’)]!?！？".indexOf(t.charAt(i + 1)) >= 0)
                    cur.append(t.charAt(++i));
                String s = cur.toString().trim();
                if (!s.isEmpty()) out.add(s);
                cur.setLength(0);
                while (i + 1 < t.length() && t.charAt(i + 1) == ' ') i++;
            }
        }
        String rest = cur.toString().trim();
        if (!rest.isEmpty()) out.add(rest);
        return out;
    }
    /**
     * Cues from timestamp-less text: split into sentences and spread them
     * over the audio duration proportionally to sentence length. Unknown
     * duration (<=0) falls back to roughly 4s per sentence.
     */
    public static List<Cue> estimateCuesFromText(String text, long durationMs) {
        List<String> sentences = segmentText(text);
        List<Cue> out = new ArrayList<>();
        if (sentences.isEmpty()) return out;
        long total = durationMs > 0 ? durationMs : sentences.size() * 4000L;
        long weightSum = 0;
        long[] weights = new long[sentences.size()];
        for (int i = 0; i < sentences.size(); i++) {
            weights[i] = Math.max(4, sentences.get(i).replaceAll("\\s", "").length());
            weightSum += weights[i];
        }
        long cursor = 0, usedWeight = 0;
        for (int i = 0; i < sentences.size(); i++) {
            usedWeight += weights[i];
            long end = i == sentences.size() - 1 ? total
                : Math.round((double) total * usedWeight / weightSum);
            if (end <= cursor) end = cursor + 500;
            out.add(new Cue(cursor, end, sentences.get(i)));
            cursor = end;
        }
        return out;
    }
    // ---------- v0.15: one-sentence-per-cue segmentation ----------
    /** Sentences longer than this many words get a secondary clause split. */
    public static final int SEG_MAX_WORDS = 22;
    /** Cues longer than this get split even when the word count is modest. */
    public static final long SEG_MAX_MS = 8000;

    private static final java.util.Set<String> CLAUSE_WORDS = new java.util.HashSet<>(
        java.util.Arrays.asList("and", "but", "so", "because", "which", "who", "whom",
            "whose", "where", "when", "while", "although", "though", "if", "then",
            "however", "therefore", "meanwhile", "instead", "otherwise"));
    private static final java.util.Set<String> FILLER_WORDS = new java.util.HashSet<>(
        java.util.Arrays.asList("yeah", "ok", "okay", "yes", "no", "right", "well",
            "hmm", "uh", "um", "wow", "oh", "ah", "hey", "sure", "fine", "great",
            "thanks", "thank", "please", "sorry", "hello", "hi", "bye", "goodbye"));

    public static int wordCount(String text) {
        if (text == null || text.trim().isEmpty()) return 0;
        int n = wordsOf(text).size();
        if (n > 0) return n;
        // CJK-only text: count characters as rough word units
        int c = 0;
        for (char ch : text.toCharArray()) if (!Character.isWhitespace(ch)) c++;
        return Math.max(1, c / 2);
    }

    /**
     * Split one long sentence at clause boundaries (comma/semicolon/colon,
     * conjunctions) into pieces of at most maxWords words. Falls back to a
     * hard split near the target length when no boundary exists (e.g.
     * punctuation-less ASR output).
     */
    public static List<String> splitLongSentence(String sentence, int maxWords) {
        List<String> out = new ArrayList<>();
        String s = sentence == null ? "" : sentence.trim();
        if (s.isEmpty()) return out;
        int cap = Math.max(6, maxWords);
        String[] words = s.split("\\s+");
        if (words.length <= cap) { out.add(s); return out; }
        int chunks = (int) Math.ceil((double) words.length / cap);
        int target = (int) Math.ceil((double) words.length / chunks);
        int start = 0;
        while (words.length - start > cap) {
            int ideal = start + target;
            int best = -1, bestScore = Integer.MAX_VALUE;
            // candidate break = index of first word of the next piece
            for (int i = start + 5; i <= Math.min(words.length - 4, start + cap + 4); i++) {
                String prev = words[i - 1];
                String nextWord = words[i].toLowerCase(java.util.Locale.US)
                    .replaceAll("^[^a-z']+|[^a-z']+$", "");
                boolean punct = prev.endsWith(",") || prev.endsWith(";") || prev.endsWith(":")
                    || prev.endsWith("—") || prev.endsWith("–");
                boolean clause = CLAUSE_WORDS.contains(nextWord);
                if (!punct && !clause) continue;
                int score = Math.abs(i - ideal) * 2 - (punct ? 3 : 0) - (clause ? 2 : 0);
                if (score < bestScore) { bestScore = score; best = i; }
            }
            int cut = best > 0 ? best : ideal;
            out.add(joinWords(words, start, cut));
            start = cut;
        }
        if (start < words.length) out.add(joinWords(words, start, words.length));
        return out;
    }
    private static String joinWords(String[] words, int from, int to) {
        StringBuilder sb = new StringBuilder();
        for (int i = from; i < to; i++) {
            if (sb.length() > 0) sb.append(' ');
            sb.append(words[i]);
        }
        return sb.toString().trim();
    }

    /** True for tiny fragments (Yeah. / OK. / single words) that should merge. */
    public static boolean isFragment(String sentence) {
        int n = wordCount(sentence);
        if (n == 0) return true;
        if (n >= 3) return false;
        if (n == 1) return true;
        // two-word pieces merge only when both words are filler-like
        // ("Yeah right." / "OK sure."), so real short sentences
        // ("Hello world.") stay their own cue
        List<String> ws = wordsOf(sentence);
        if (ws.size() != 2) return false;
        return FILLER_WORDS.contains(ws.get(0).toLowerCase(java.util.Locale.US))
            && FILLER_WORDS.contains(ws.get(1).toLowerCase(java.util.Locale.US));
    }

    /** Merge fragment sentences into a neighbour so cues are not tiny scraps. */
    public static List<String> mergeFragments(List<String> sentences) {
        List<String> out = new ArrayList<>();
        for (String s : sentences) {
            String t = s == null ? "" : s.trim();
            if (t.isEmpty()) continue;
            if (isFragment(t) && !out.isEmpty()
                    && wordCount(out.get(out.size() - 1)) + wordCount(t) <= SEG_MAX_WORDS + 4) {
                out.set(out.size() - 1, out.get(out.size() - 1) + " " + t);
            } else {
                out.add(t);
            }
        }
        // leading fragment merges forward
        if (out.size() > 1 && isFragment(out.get(0))
                && wordCount(out.get(0)) + wordCount(out.get(1)) <= SEG_MAX_WORDS + 4) {
            out.set(1, out.get(0) + " " + out.get(1));
            out.remove(0);
        }
        return out;
    }

    /**
     * Full one-sentence-per-segment pass over plain text: sentence split,
     * secondary clause split for over-long sentences, fragment merge.
     */
    public static List<String> segmentText(String text) {
        List<String> pieces = new ArrayList<>();
        for (String s : splitSentences(text)) {
            if (isGarbageCueText(s)) continue; // v0.22: "。" / stray kana
            pieces.addAll(splitLongSentence(s, SEG_MAX_WORDS));
        }
        return filterGarbageSentences(mergeFragments(pieces));
    }

    private static List<String> filterGarbageSentences(List<String> in) {
        List<String> out = new ArrayList<>();
        for (String s : in) if (!isGarbageCueText(s)) out.add(s);
        return out;
    }

    public static final class ResegmentResult {
        public List<Cue> cues = new ArrayList<>();
        public int splitCues = 0;          // original cues that were split
        public int mergedCues = 0;         // fragment cues merged into a neighbour
        public int clearedTranslations = 0; // translations dropped (need re-translate)
    }

    /**
     * Re-segment existing cues into one sentence per cue. Long cues split at
     * sentence/clause boundaries with times redistributed proportionally to
     * word count inside the original span (monotonic, non-overlapping,
     * covering the original duration); fragment cues merge into the previous
     * cue when the gap is small. Translations survive only on cues that were
     * not split (merged cues keep the joined translation when both sides had
     * one); split pieces lose theirs so AI译文 can refill them exactly.
     */
    public static ResegmentResult resegmentCues(List<Cue> input) {
        ResegmentResult r = new ResegmentResult();
        if (input == null || input.isEmpty()) return r;
        // 1) merge fragment cues into the previous cue (small gap only)
        List<Cue> merged = new ArrayList<>();
        for (Cue q : input) {
            if (q == null || q.text == null || q.text.trim().isEmpty()) continue;
            if (isGarbageCueText(q.text)) continue; // v0.22 drop ASR garbage
            Cue prev = merged.isEmpty() ? null : merged.get(merged.size() - 1);
            if (prev != null && isFragment(q.text)
                    && q.startMs - prev.endMs <= 1200
                    && wordCount(prev.text) + wordCount(q.text) <= SEG_MAX_WORDS + 4) {
                prev.text = prev.text.trim() + " " + q.text.trim();
                prev.endMs = Math.max(prev.endMs, q.endMs);
                String a = prev.translation == null ? "" : prev.translation.trim();
                String b = q.translation == null ? "" : q.translation.trim();
                if (!a.isEmpty() && !b.isEmpty()) prev.translation = a + b;
                else if (!a.isEmpty() || !b.isEmpty()) {
                    prev.translation = "";
                    r.clearedTranslations++;
                }
                r.mergedCues++;
            } else {
                Cue copy = new Cue(q.startMs, Math.max(q.endMs, q.startMs + 200), q.text.trim());
                copy.translation = q.translation == null ? "" : q.translation;
                merged.add(copy);
            }
        }
        // 2) split long cues, redistributing time by word count
        for (Cue q : merged) {
            long dur = Math.max(200, q.endMs - q.startMs);
            List<String> pieces = new ArrayList<>();
            int cueWords = Math.max(1, wordCount(q.text));
            for (String s : splitSentences(q.text)) {
                int words = wordCount(s);
                int cap = SEG_MAX_WORDS;
                // estimated time this sentence occupies inside the cue;
                // split by duration only when that share exceeds ~8s
                long estMs = dur * words / cueWords;
                if (estMs > SEG_MAX_MS && words > 10) {
                    int byTime = (int) Math.ceil((double) estMs / SEG_MAX_MS);
                    cap = Math.min(cap, Math.max(6,
                        (int) Math.ceil((double) words / byTime)));
                }
                pieces.addAll(splitLongSentence(s, cap));
            }
            pieces = mergeFragments(pieces);
            if (pieces.size() <= 1) {
                r.cues.add(q);
                continue;
            }
            r.splitCues++;
            if (q.translation != null && !q.translation.trim().isEmpty())
                r.clearedTranslations++;
            long totalWeight = 0;
            long[] weights = new long[pieces.size()];
            for (int i = 0; i < pieces.size(); i++) {
                // v0.29: duration tracks characters spoken better than word count
                weights[i] = Math.max(4, pieces.get(i).replaceAll("\\s", "").length());
                totalWeight += weights[i];
            }
            long cursor = q.startMs, used = 0;
            for (int i = 0; i < pieces.size(); i++) {
                used += weights[i];
                long end;
                if (i == pieces.size() - 1) {
                    end = q.endMs;
                } else {
                    end = q.startMs + Math.round((double) dur * used / totalWeight);
                    // keep every piece visible and leave room for the rest
                    long reserve = (pieces.size() - 1 - i) * 200L;
                    end = Math.max(cursor + 200, Math.min(end, q.endMs - reserve));
                    if (end <= cursor) end = cursor + 200;
                }
                if (end <= cursor) end = cursor + 200;
                r.cues.add(new Cue(cursor, end, pieces.get(i)));
                cursor = end;
            }
        }
        return r;
    }

    /**
     * True when a transcript is long but has almost no sentence-ending
     * punctuation (some ASR models return unpunctuated text), so an LLM
     * punctuation pass is worthwhile.
     */
    public static boolean needsPunctuation(String text) {
        String t = cleanTranscriptionText(text == null ? "" : text);
        int words = wordCount(t);
        if (words < 30) return false;
        int sentences = splitSentences(t).size();
        return sentences <= 1 || (double) words / Math.max(1, sentences) > 28;
    }
    public static boolean needsPunctuation(List<Cue> cues) {
        if (cues == null || cues.isEmpty()) return false;
        StringBuilder sb = new StringBuilder();
        for (Cue q : cues) sb.append(q.text).append(' ');
        return needsPunctuation(sb.toString());
    }

    public static String punctuateSystem() {
        return "你是英文断句助手。用户给你一段没有标点的英文转录文本，"
            + "请只做断句和添加标点：一句一行，每行是一句完整的话，句末加 . ? 或 !。"
            + "严格不要增删、替换或改动任何单词，不要翻译，不要解释，不要编号，不要合并成一段。";
    }
    public static String punctuateUser(String chunk) {
        return "请把下面这段转录断句，一句一行：\n" + chunk;
    }

    /**
     * Parse LLM punctuation output (one sentence per line) and validate that
     * the words were preserved. Returns an empty list when the reply looks
     * unusable (caller falls back to word-count segmentation).
     */
    public static List<String> parsePunctuatedLines(String content, String originalChunk) {
        List<String> lines = new ArrayList<>();
        if (content == null) return lines;
        for (String raw : content.split("\n")) {
            String line = raw.trim()
                .replaceAll("^```[A-Za-z]*$", "")
                .replaceAll("^[\\-*•]\\s+", "")
                .replaceAll("^\\d+\\s*[.、:：)]\\s*", "")
                .replaceAll("^\"|\"$", "")
                .trim();
            if (!line.isEmpty()) lines.add(line);
        }
        if (lines.isEmpty()) return lines;
        // a single unbroken line means the model did not segment
        if (lines.size() == 1 && wordCount(lines.get(0)) > SEG_MAX_WORDS)
            return new ArrayList<>();
        int origWords = wordCount(originalChunk);
        int newWords = 0;
        for (String l : lines) newWords += wordCount(l);
        if (origWords > 0 && Math.abs(newWords - origWords) > Math.max(4, origWords * 0.15))
            return new ArrayList<>();
        // first/last word sanity (catches summaries / translations)
        List<String> ow = wordsOf(originalChunk == null ? "" : originalChunk);
        List<String> nw = wordsOf(String.join(" ", lines));
        if (!ow.isEmpty() && !nw.isEmpty()) {
            if (!ow.get(0).equalsIgnoreCase(nw.get(0))
                    || !ow.get(ow.size() - 1).equalsIgnoreCase(nw.get(nw.size() - 1)))
                return new ArrayList<>();
        }
        List<String> pieces = new ArrayList<>();
        for (String l : lines) pieces.addAll(splitLongSentence(l, SEG_MAX_WORDS));
        return mergeFragments(pieces);
    }

    /** Split a long transcript into ~maxWords chunks on word boundaries. */
    public static List<String> chunkTextByWords(String text, int maxWords) {
        List<String> out = new ArrayList<>();
        String t = cleanTranscriptionText(text == null ? "" : text);
        if (t.isEmpty()) return out;
        String[] words = t.split("\\s+");
        int cap = Math.max(10, maxWords);
        for (int i = 0; i < words.length; i += cap)
            out.add(joinWords(words, i, Math.min(words.length, i + cap)));
        return out;
    }

    /**
     * Place punctuated sentences onto the original cues' timeline by word
     * offset interpolation, preserving the original start/end span and
     * monotonic non-overlapping times.
     */
    public static List<Cue> mapSentencesToTimeline(List<String> sentences, List<Cue> original) {
        List<Cue> out = new ArrayList<>();
        if (sentences == null || sentences.isEmpty()
                || original == null || original.isEmpty()) return out;
        int totalWords = 0;
        for (Cue q : original) totalWords += Math.max(1, wordCount(q.text));
        long spanStart = original.get(0).startMs;
        long spanEnd = Math.max(spanStart + 1000, original.get(original.size() - 1).endMs);
        // word-offset -> time via the original cue containing that word
        java.util.function.IntToLongFunction timeAtWord = offset -> {
            int acc = 0;
            for (Cue q : original) {
                int w = Math.max(1, wordCount(q.text));
                if (offset <= acc + w) {
                    double frac = w == 0 ? 0 : (double) (offset - acc) / w;
                    return q.startMs + Math.round((q.endMs - q.startMs)
                        * Math.max(0, Math.min(1, frac)));
                }
                acc += w;
            }
            return spanEnd;
        };
        int sentenceWords = 0;
        for (String s : sentences) sentenceWords += Math.max(1, wordCount(s));
        int offset = 0;
        long cursor = spanStart;
        for (int i = 0; i < sentences.size(); i++) {
            int w = Math.max(1, wordCount(sentences.get(i)));
            // scale offsets if the LLM slightly changed the word count
            int scaledEnd = sentenceWords == 0 ? totalWords
                : (int) Math.round((double) (offset + w) * totalWords / sentenceWords);
            long end = i == sentences.size() - 1 ? spanEnd : timeAtWord.applyAsLong(scaledEnd);
            long reserve = (sentences.size() - 1 - i) * 200L;
            if (i < sentences.size() - 1)
                end = Math.max(cursor + 200, Math.min(end, spanEnd - reserve));
            if (end <= cursor) end = cursor + 200;
            out.add(new Cue(cursor, end, sentences.get(i).trim()));
            cursor = end;
            offset += w;
        }
        return out;
    }

    public static List<Cue> parseTranscription(String body) {
        return parseTranscription(body, 0);
    }
    public static List<Cue> parseTranscription(String body, long durationMs) {
        return parseTranscriptionResult(body, durationMs).cues;
    }
    /**
     * Parse a transcription response. Both paths run the v0.15
     * one-sentence-per-cue segmentation: segments (Groq/Whisper verbose_json)
     * keep their timestamps (redistributed inside each segment when split);
     * text-only responses (e.g. SenseVoiceSmall via SiliconFlow) fall back to
     * sentence splitting + estimated timeline.
     */

    /**
     * v0.29: word-level timestamps (Groq/Whisper verbose_json words[])
     * -> one-sentence cues whose start is the first word's start minus
     * the lead-in, instead of redistributing a segment span by word
     * count. Returns empty when words are missing/unusable so the
     * caller falls back to segment timestamps.
     */
    public static List<Cue> cuesFromWordTimestamps(List<Object> words) {
        List<Cue> out = new ArrayList<>();
        if (words == null || words.size() < 3) return out;
        List<String> texts = new ArrayList<>();
        List<Long> starts = new ArrayList<>(), ends = new ArrayList<>();
        for (Object o : words) {
            Map<String, Object> m = asMap(o);
            String w = cleanTranscriptionText(asStr(m.get("word")));
            if (w.isEmpty()) w = cleanTranscriptionText(asStr(m.get("text")));
            if (w.isEmpty() || isGarbageCueText(w)) continue;
            long st = Math.round(asNum(m.get("start")) * 1000);
            long en = Math.round(asNum(m.get("end")) * 1000);
            if (!starts.isEmpty() && st < starts.get(starts.size() - 1) - 500)
                return new ArrayList<>(); // non-monotonic: unusable
            texts.add(w); starts.add(st);
            ends.add(Math.max(en, st + 80));
        }
        if (texts.size() < 3) return new ArrayList<>();
        int groupStart = 0;
        for (int i = 0; i < texts.size(); i++) {
            boolean sentenceEnd = tokenEndsSentence(
                String.join(" ", texts.subList(groupStart, i + 1)), texts.get(i));
            boolean longRun = i - groupStart + 1 >= SEG_MAX_WORDS + 10;
            if (!sentenceEnd && !longRun && i != texts.size() - 1) continue;
            String text = cleanTranscriptionText(
                String.join(" ", texts.subList(groupStart, i + 1)));
            if (!text.isEmpty() && !isGarbageCueText(text)) {
                Cue prev = out.isEmpty() ? null : out.get(out.size() - 1);
                long startMs = Math.max(0, starts.get(groupStart) - CUE_LEAD_IN_MS);
                if (prev != null) startMs = Math.max(startMs,
                    Math.min(starts.get(groupStart), prev.endMs));
                long endMs = Math.max(ends.get(i), startMs + 300);
                if (prev != null && isFragment(text)
                        && startMs - prev.endMs <= 1200
                        && wordCount(prev.text) + wordCount(text) <= SEG_MAX_WORDS + 4) {
                    prev.text = prev.text.trim() + " " + text;
                    prev.endMs = Math.max(prev.endMs, endMs);
                } else {
                    if (prev != null && startMs < prev.endMs)
                        prev.endMs = Math.max(prev.startMs + 200, startMs);
                    out.add(new Cue(startMs, endMs, text));
                }
            }
            groupStart = i + 1;
        }
        return out;
    }

    /**
     * v0.29: only ask for word timestamps where they are known to work
     * (Groq / Whisper-style models). SenseVoice via SiliconFlow rejects
     * verbose params; asking there would cost an extra failed upload
     * before the plain-json retry.
     */
    public static boolean wantsWordTimestamps(String baseUrl, String model) {
        String b = baseUrl == null ? "" : baseUrl.toLowerCase(java.util.Locale.US);
        String m = model == null ? "" : model.toLowerCase(java.util.Locale.US);
        return b.contains("groq.com") || m.contains("whisper");
    }

    public static TranscriptionResult parseTranscriptionResult(String body, long durationMs) {
        TranscriptionResult r = new TranscriptionResult();
        if (body == null) return r;
        String t = body.trim();
        if (!t.startsWith("{")) {
            r.cues = filterTranscriptionCues(resegmentCues(parseSubtitles(t)).cues); // srt/vtt fallback
            return r;
        }
        Map<String, Object> root = asMap(parseJson(t));
        // v0.29: word timestamps beat segment redistribution when present
        List<Cue> wordCues = cuesFromWordTimestamps(asList(root.get("words")));
        if (!wordCues.isEmpty()) {
            r.cues = filterTranscriptionCues(wordCues);
            StringBuilder wt = new StringBuilder();
            for (Cue q : wordCues) {
                if (wt.length() > 0) wt.append(' ');
                wt.append(q.text);
            }
            r.rawText = wt.toString();
            r.needsPunctuation = needsPunctuation(r.rawText);
            return r;
        }
        List<Cue> raw = new ArrayList<>();
        StringBuilder rawText = new StringBuilder();
        for (Object seg : asList(root.get("segments"))) {
            Map<String, Object> m = asMap(seg);
            String text = cleanTranscriptionText(asStr(m.get("text")));
            if (text.isEmpty() || isGarbageCueText(text)) continue; // v0.22
            long start = (long) (asNum(m.get("start")) * 1000);
            long end = (long) (asNum(m.get("end")) * 1000);
            raw.add(new Cue(start, Math.max(end, start + 500), text));
            if (rawText.length() > 0) rawText.append(' ');
            rawText.append(text);
        }
        if (!raw.isEmpty()) {
            r.cues = filterTranscriptionCues(resegmentCues(raw).cues);
            r.rawText = rawText.toString();
        } else if (root.get("text") != null) {
            String text = cleanTranscriptionText(asStr(root.get("text")));
            if (!text.isEmpty()) {
                long dur = durationMs;
                if (dur <= 0 && asNum(root.get("duration")) > 0)
                    dur = (long) (asNum(root.get("duration")) * 1000);
                r.cues = filterTranscriptionCues(estimateCuesFromText(text, dur));
                r.estimatedTimeline = !r.cues.isEmpty();
                r.rawText = text;
            }
        }
        r.needsPunctuation = needsPunctuation(r.rawText);
        return r;
    }

    // ---------- v0.18: Alibaba Bailian (DashScope) ASR ----------
    // qwen-audio-3.1-asr-flash is called synchronously with a Base64 Data URI
    // (local file, <=5 min) on the DashScope multimodal-generation endpoint.
    // Sentence timestamps only arrive over SSE (X-DashScope-SSE: enable):
    // each event's output.sentence carries sentence_id / begin_time /
    // end_time (ms) / text / sentence_end / words[]. The non-streaming reply
    // only has the last sentence plus full output.text, so both shapes are
    // parsed tolerantly. Bailian sentences map to cues as-is (real timeline,
    // no resegment/estimated redistribution).
    /** Audio format for the Bailian request: the file's actual extension. */
    public static String audioFormatForName(String name) {
        if (name == null) return "mp3";
        String n = name.trim().toLowerCase();
        int dot = n.lastIndexOf('.');
        if (dot < 0 || dot == n.length() - 1) return "mp3";
        String ext = n.substring(dot + 1);
        return ext.matches("[a-z0-9]{2,5}") ? ext : "mp3";
    }
    public static String mimeForFormat(String format) {
        String f = format == null ? "" : format.trim().toLowerCase();
        if (f.equals("mp3")) return "audio/mpeg";
        if (f.equals("wav")) return "audio/wav";
        if (f.equals("m4a")) return "audio/mp4";
        if (f.equals("aac")) return "audio/aac";
        if (f.equals("flac")) return "audio/flac";
        if (f.equals("ogg")) return "audio/ogg";
        if (f.equals("opus")) return "audio/opus";
        if (f.equals("amr")) return "audio/amr";
        if (f.equals("mp4") || f.equals("m4v")) return "video/mp4";
        if (f.equals("mov")) return "video/quicktime";
        if (f.equals("webm")) return "video/webm";
        return f.isEmpty() ? "audio/mpeg" : "audio/" + f;
    }
    public static String bailianDataUri(String base64, String format) {
        return "data:" + mimeForFormat(format) + ";base64," + (base64 == null ? "" : base64);
    }
    /** DashScope multimodal-generation request for qwen-audio-3.1-asr-flash. */
    public static String bailianAsrRequestJson(String model, String base64, String format) {
        String f = format == null || format.trim().isEmpty() ? "mp3" : format.trim().toLowerCase();
        return "{\"model\":" + jsonStr(model)
            + ",\"input\":{\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"input_audio\","
            + "\"input_audio\":{\"data\":" + jsonStr(bailianDataUri(base64, f)) + "}}]}]}"
            + ",\"parameters\":{\"format\":" + jsonStr(f) + ",\"language_hints\":[\"en\"]}}";
    }
    /** Compatible-mode chat request for qwen3-asr-flash (text only, no timestamps). */
    public static String bailianChatAsrRequestJson(String model, String base64, String format) {
        return "{\"model\":" + jsonStr(model)
            + ",\"messages\":[{\"role\":\"user\",\"content\":[{\"type\":\"input_audio\","
            + "\"input_audio\":{\"data\":" + jsonStr(bailianDataUri(base64, format)) + "}}]}]"
            + ",\"asr_options\":{\"language\":\"en\"}}";
    }

    private static final class BailianSentence {
        String id = ""; long beginMs, endMs; String text = ""; boolean end;
    }
    /** Read one output.sentence-shaped map; null when it has no usable text. */
    private static BailianSentence bailianSentenceOf(Map<String, Object> m) {
        if (m == null || m.isEmpty()) return null;
        String text = cleanTranscriptionText(asStr(m.get("text")));
        if (text.isEmpty()) return null;
        BailianSentence b = new BailianSentence();
        Object sid = m.get("sentence_id");
        b.id = sid == null ? "" : (sid instanceof Number
            ? String.valueOf(((Number) sid).longValue()) : asStr(sid).trim());
        if (m.get("begin_time") != null) b.beginMs = (long) asNum(m.get("begin_time"));
        else if (m.get("start_time") != null) b.beginMs = (long) asNum(m.get("start_time"));
        else if (m.get("start") != null) b.beginMs = (long) (asNum(m.get("start")) * 1000);
        if (m.get("end_time") != null) b.endMs = (long) asNum(m.get("end_time"));
        else if (m.get("end") != null) b.endMs = (long) (asNum(m.get("end")) * 1000);
        b.text = text;
        b.end = Boolean.TRUE.equals(m.get("sentence_end"));
        if (b.id.isEmpty()) b.id = "t" + b.beginMs;
        return b;
    }
    /** Keep the sentence_end=true final version per id; else the last event. */
    private static void putBailianSentence(Map<String, BailianSentence> byId,
                                           BailianSentence b) {
        if (b == null) return;
        BailianSentence prev = byId.get(b.id);
        if (prev != null && prev.end && !b.end) return;
        byId.put(b.id, b);
    }
    /** Collect sentences/full-text/error from one DashScope/OpenAI-shaped root. */
    private static void collectBailian(Map<String, Object> root,
            Map<String, BailianSentence> byId, String[] fullText, String[] error) {
        if (root == null || root.isEmpty()) return;
        String code = asStr(root.get("code")).trim();
        String message = asStr(root.get("message")).trim();
        if (!code.isEmpty() && !"200".equals(code) && !message.isEmpty())
            error[0] = code + ": " + message;
        Map<String, Object> out = asMap(root.get("output"));
        for (Object o : asList(out.get("sentences")))
            putBailianSentence(byId, bailianSentenceOf(asMap(o)));
        putBailianSentence(byId, bailianSentenceOf(asMap(out.get("sentence"))));
        String text = cleanTranscriptionText(asStr(out.get("text")));
        if (text.length() > fullText[0].length()) fullText[0] = text;
        // choices[].message.content (string or [{text:...}]) text fallback
        List<Object> choices = asList(out.get("choices"));
        if (choices.isEmpty()) choices = asList(root.get("choices"));
        for (Object c : choices) {
            Object content = asMap(asMap(c).get("message")).get("content");
            String t = "";
            if (content instanceof String) t = cleanTranscriptionText((String) content);
            else for (Object part : asList(content)) {
                String pt = cleanTranscriptionText(asStr(asMap(part).get("text")));
                if (!pt.isEmpty()) t = t.isEmpty() ? pt : t + " " + pt;
            }
            if (t.length() > fullText[0].length()) fullText[0] = t;
        }
        Map<String, Object> err = asMap(root.get("error"));
        if (!err.isEmpty() && !asStr(err.get("message")).trim().isEmpty())
            error[0] = asStr(err.get("message")).trim();
    }
    private static TranscriptionResult finishBailian(Map<String, BailianSentence> byId,
            String fullText, String error, long durationMs) {
        TranscriptionResult r = new TranscriptionResult();
        r.error = error == null ? "" : error;
        List<BailianSentence> sentences = new ArrayList<>(byId.values());
        sentences.sort((a, b) -> Long.compare(a.beginMs, b.beginMs));
        String joined = "";
        for (BailianSentence b : sentences)
            joined = joined.isEmpty() ? b.text : joined + " " + b.text;
        // Non-streaming replies carry only the LAST sentence plus the full
        // text: when the full text is much longer, estimate from it instead
        // of keeping a single trailing cue.
        boolean textMuchLonger = fullText.length() > joined.length() * 3 / 2 + 20
            && splitSentences(fullText).size() > sentences.size();
        if (!sentences.isEmpty() && !textMuchLonger) {
            for (BailianSentence b : sentences) {
                if (isGarbageCueText(b.text)) continue; // v0.22
                // v0.29: lead-in before the sentence begin, not into prev
                long startMs = Math.max(0, b.beginMs - CUE_LEAD_IN_MS);
                if (!r.cues.isEmpty()) startMs = Math.max(startMs,
                    Math.min(b.beginMs, r.cues.get(r.cues.size() - 1).endMs));
                r.cues.add(new Cue(startMs,
                    Math.max(b.endMs, startMs + 200), b.text));
            }
            r.cues = filterHallucinationCues(r.cues); // v0.24 non-speech fillers
            r.rawText = joined;
            r.estimatedTimeline = false;
            r.needsPunctuation = false; // Bailian sentences arrive punctuated
            return r;
        }
        String text = fullText.isEmpty() ? joined : fullText;
        if (!text.isEmpty()) {
            r.cues = filterTranscriptionCues(estimateCuesFromText(text, durationMs));
            r.estimatedTimeline = !r.cues.isEmpty();
            r.rawText = text;
            r.needsPunctuation = needsPunctuation(text);
        }
        return r;
    }
    /**
     * Parse a Bailian SSE stream: "data:{...}" lines, sentence_end=true
     * events are the final sentence versions (partial events for the same
     * sentence_id are superseded; word timestamps are ignored).
     */
    public static TranscriptionResult parseBailianAsrSse(String body, long durationMs) {
        Map<String, BailianSentence> byId = new LinkedHashMap<>();
        String[] fullText = {""}, error = {""};
        if (body != null) {
            for (String rawLine : body.split("\n")) {
                String line = rawLine.trim();
                if (line.startsWith("data:")) line = line.substring(5).trim();
                if (line.isEmpty() || "[DONE]".equals(line) || !line.startsWith("{")) continue;
                try {
                    collectBailian(asMap(parseJson(line)), byId, fullText, error);
                } catch (Exception ignored) {}
            }
        }
        return finishBailian(byId, fullText[0], error[0], durationMs);
    }
    /** Parse a non-streaming Bailian reply (output.sentences[] / sentence+text). */
    public static TranscriptionResult parseBailianAsrJson(String body, long durationMs) {
        if (body == null || body.trim().isEmpty()) return new TranscriptionResult();
        String t = body.trim();
        if (t.contains("\ndata:") || t.startsWith("data:"))
            return parseBailianAsrSse(body, durationMs);
        Map<String, BailianSentence> byId = new LinkedHashMap<>();
        String[] fullText = {""}, error = {""};
        try {
            collectBailian(asMap(parseJson(t)), byId, fullText, error);
        } catch (Exception ignored) {}
        return finishBailian(byId, fullText[0], error[0], durationMs);
    }

    // ---------- Baidu Netdisk ----------
    public static String enc(String s) {
        try { return URLEncoder.encode(s, "UTF-8"); } catch (UnsupportedEncodingException e) { return s; }
    }
    public static String baiduAuthorizeUrl(String appKey, String redirectUri) {
        return "https://openapi.baidu.com/oauth/2.0/authorize?response_type=code&client_id="
            + enc(appKey) + "&redirect_uri=" + enc(redirectUri) + "&scope=basic,netdisk&display=mobile";
    }
    public static String baiduTokenUrl(String appKey, String secret, String code, String redirectUri) {
        return "https://openapi.baidu.com/oauth/2.0/token?grant_type=authorization_code&code=" + enc(code)
            + "&client_id=" + enc(appKey) + "&client_secret=" + enc(secret) + "&redirect_uri=" + enc(redirectUri);
    }
    public static String baiduRefreshUrl(String appKey, String secret, String refreshToken) {
        return "https://openapi.baidu.com/oauth/2.0/token?grant_type=refresh_token&refresh_token=" + enc(refreshToken)
            + "&client_id=" + enc(appKey) + "&client_secret=" + enc(secret);
    }
    public static String baiduListUrl(String accessToken, String dir, int start) {
        return "https://pan.baidu.com/rest/2.0/xpan/file?method=list&dir=" + enc(dir)
            + "&order=name&start=" + start + "&limit=1000&access_token=" + enc(accessToken);
    }
    public static String baiduFilemetasUrl(String accessToken, long fsId) {
        return "https://pan.baidu.com/rest/2.0/xpan/multimedia?method=filemetas&access_token=" + enc(accessToken)
            + "&fsids=" + enc("[" + fsId + "]") + "&dlink=1";
    }
    /** Extract code= from a redirect URL, or null. */
    public static String extractCode(String url) {
        if (url == null) return null;
        Matcher m = Pattern.compile("[?&]code=([^&#]+)").matcher(url);
        if (!m.find()) return null;
        try { return java.net.URLDecoder.decode(m.group(1), "UTF-8"); } catch (Exception e) { return m.group(1); }
    }
    public static Map<String, String> parseTokenResponse(String body) {
        Map<String, Object> root = asMap(parseJson(body == null ? "{}" : body));
        Map<String, String> out = new LinkedHashMap<>();
        for (String k : new String[]{"access_token", "refresh_token", "error", "error_description", "expires_in"})
            if (root.get(k) != null) out.put(k, asStr(root.get(k)));
        return out;
    }
    public static List<BaiduFile> parseBaiduList(String body) {
        Map<String, Object> root = asMap(parseJson(body == null ? "{}" : body));
        List<BaiduFile> out = new ArrayList<>();
        for (Object o : asList(root.get("list"))) {
            Map<String, Object> m = asMap(o);
            BaiduFile f = new BaiduFile();
            f.fsId = (long) asNum(m.get("fs_id"));
            f.path = asStr(m.get("path"));
            f.name = asStr(m.get("server_filename"));
            if (f.name.isEmpty() && f.path.contains("/")) f.name = f.path.substring(f.path.lastIndexOf('/') + 1);
            f.isDir = (int) asNum(m.get("isdir")) == 1;
            f.size = (long) asNum(m.get("size"));
            f.mtime = (long) asNum(m.get("server_mtime"));
            if (f.mtime <= 0) f.mtime = (long) asNum(m.get("local_mtime"));
            out.add(f);
        }
        return out;
    }
    public static String parseDlink(String body) {
        Map<String, Object> root = asMap(parseJson(body == null ? "{}" : body));
        for (Object o : asList(root.get("list"))) {
            String d = asStr(asMap(o).get("dlink"));
            if (!d.isEmpty()) return d;
        }
        return "";
    }
    public static int baiduErrno(String body) {
        Map<String, Object> root = asMap(parseJson(body == null ? "{}" : body));
        return (int) asNum(root.get("errno"));
    }
    public static boolean isMedia(String name) {
        String n = name.toLowerCase();
        return n.matches(".*\\.(mp3|m4a|aac|wav|flac|ogg|opus|mp4|mkv|mov|avi|webm|m4v)$");
    }
    public static boolean isSubtitle(String name) {
        String n = name.toLowerCase();
        return n.endsWith(".srt") || n.endsWith(".vtt") || n.endsWith(".lrc");
    }

    // ---------- v0.4: Baidu streaming playback ----------
    /**
     * Playable/downloadable URL for a dlink: Baidu requires the access_token
     * appended. dlinks are short-lived; callers must fetch a fresh one on each
     * open and never persist the result.
     */
    public static String streamUrl(String dlink, String accessToken) {
        if (dlink == null || dlink.isEmpty()) return "";
        if (dlink.contains("access_token=")) return dlink;
        return dlink + (dlink.contains("?") ? "&" : "?") + "access_token=" + enc(accessToken);
    }
    /** Headers Baidu's CDN expects on dlink requests (streaming and download). */
    public static Map<String, String> streamHeaders() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("User-Agent", "pan.baidu.com");
        return h;
    }
    public static boolean isVideoName(String name) {
        return name != null && name.toLowerCase().matches(".*\\.(mp4|mkv|mov|avi|webm|m4v)$");
    }

    // ---------- v0.5: AI subtitles for cloud items + streaming cache ----------
    /** Transcription upload cap of common OpenAI-compatible APIs (Groq free: 25MB). */
    public static final long AI_MAX_BYTES = 25L * 1048576;
    /** Stream-while-caching whole file only up to this size (storage/bandwidth guard). */
    public static final long CACHE_WHILE_STREAM_MAX = 32L * 1048576;
    /** Pre-download the next track only when it is at most this big (short lessons). */
    public static final long PREFETCH_DOWNLOAD_MAX = 16L * 1048576;
    /** Reuse a fetched dlink this long instead of re-calling filemetas. */
    public static final long DLINK_TTL_MS = 8L * 60 * 1000;

    /**
     * How AI subtitles should proceed for an item:
     * "local" transcribe the local file, "download" fetch the cloud file first,
     * "too_big" over the upload cap, "missing" nothing to transcribe.
     */
    public static String transcriptionPlan(boolean localExists, boolean isCloud, long sizeBytes) {
        if (sizeBytes > AI_MAX_BYTES) return "too_big";
        if (localExists) return "local";
        if (isCloud) return "download";
        return "missing";
    }
    /** Cache the whole file in background while streaming (unknown size: try, capped by caller). */
    public static boolean shouldCacheWhileStreaming(long sizeBytes) {
        return sizeBytes <= CACHE_WHILE_STREAM_MAX;
    }
    public static boolean shouldPrefetchDownload(long sizeBytes) {
        return sizeBytes > 0 && sizeBytes <= PREFETCH_DOWNLOAD_MAX;
    }
    public static boolean dlinkFresh(long fetchedAtMs, long nowMs) {
        return fetchedAtMs > 0 && nowMs >= fetchedAtMs && nowMs - fetchedAtMs < DLINK_TTL_MS;
    }
    /** Index of the track to prefetch (next in sequence; -1 when none / loop-one). */
    public static int prefetchIndex(int idx, int size, int playMode) {
        if (size <= 1 || idx < 0 || idx >= size || playMode == MODE_LOOP_ONE) return -1;
        return (idx + 1) % size;
    }
    /** Human-readable transcription API error (no key/secret leakage). */
    public static String aiErrorMessage(int httpCode, String body) {
        return aiErrorMessage(httpCode, body, "");
    }
    /** Same, with provider-aware hints (Key prefix / mainland-direct preset). */
    public static String aiErrorMessage(int httpCode, String body, String base) {
        String b = body == null ? "" : body;
        // Bailian free-tier exhaustion (console "stop when free quota runs out")
        if (b.contains("FreeTierOnly") || b.contains("AllocationQuota"))
            return "阿里云百炼免费额度已用完（HTTP " + httpCode + "）：控制台开启了"
                + "「免费额度用完即停」且该模型额度耗尽。请确认地域为华北2（北京）、"
                + "换一个还有免费额度的模型，或在百炼控制台关闭用完即停转为按量付费"
                + "（会扣费），也可切换硅基流动/智谱GLM/Groq";
        if (httpCode == 401 || httpCode == 403)
            return "API Key 无效或没有权限（HTTP " + httpCode + "），请检查 Key 是否与服务商匹配"
                + (isSiliconFlowBase(base) ? "（硅基流动 Key 应为 sk- 开头）"
                    : isBailianBase(base) ? "（百炼 Key 应为 sk- 开头、地域华北2·北京；"
                        + "sk-sp-/sk-ws- 订阅套餐 Key 不能用于按量 API）"
                    : isZhipuBase(base) ? "（智谱 Key 应为 id.secret 格式、中间有点，并确认已实名）"
                    : isGroqBase(base) ? "（Groq Key 应为 gsk_ 开头）" : "")
                + "，并核对设置里的接口地址";
        if (httpCode == 429)
            return "接口额度/频率超限（HTTP 429），免费额度可能用完或请求太密，稍后再试"
                + (isZhipuBase(base) ? "（智谱免费模型并发按账号等级限流，App 已自动退避降并发）" : "");
        if (httpCode == 413)
            return "文件超过接口大小上限（HTTP 413，常见上限 25MB），请截取或压缩后再试";
        if (httpCode == 400 && (b.contains("model") || b.contains("Model")))
            return "模型名可能不对（HTTP 400），请核对设置里的模型"
                + (isSiliconFlowBase(base) ? "，如转录 " + SILICONFLOW_TRANSCRIBE_MODEL
                    + "、对话 " + SILICONFLOW_CHAT_MODEL
                    : isBailianBase(base) ? "，如转录 " + BAILIAN_TRANSCRIBE_MODEL
                        + "、对话 " + BAILIAN_CHAT_MODEL + "（并确认地域华北2·北京）"
                    : isZhipuBase(base) ? "，如对话 " + ZHIPU_CHAT_MODEL
                        + "（长期免费）、转录 " + ZHIPU_TRANSCRIBE_MODEL + "（付费·≤30秒）"
                    : "，如转录 whisper-large-v3-turbo、对话 openai/gpt-oss-120b");
        if (httpCode == 404)
            return "接口地址不对（HTTP 404），请核对 Base URL，如硅基流动 "
                + SILICONFLOW_BASE + "、阿里云百炼 " + BAILIAN_BASE
                + "、智谱GLM " + ZHIPU_BASE + " 或 Groq " + GROQ_BASE;
        String brief = b.length() > 200 ? b.substring(0, 200) + "…" : b;
        return "接口返回 HTTP " + httpCode + (brief.isEmpty() ? "" : "：" + brief);
    }

    // ---------- v0.2: bilingual alignment ----------
    /**
     * Attach Chinese cues to English cues by maximum time overlap; falls back
     * to nearest start. One-to-one: a Chinese cue is used at most once, so a
     * single long Chinese cue spanning the whole file can never be copied
     * under every English sentence (v0.16 fix for whole-paragraph repeats).
     */
    public static int alignTranslations(List<Cue> en, List<Cue> zh) {
        // v0.23: monotonic DP alignment instead of greedy max-overlap.
        // Greedy let a zh cue whose window extends into the next sentence
        // be stolen by the wrong en cue, shifting every translation by
        // one (user screenshot: "No, I'm still working on it." carried
        // the next line's Chinese). DP keeps en/zh order, scores matches
        // by overlap minus start-time distance, and may skip either side.
        if (en == null || zh == null || en.isEmpty() || zh.isEmpty()) return 0;
        int n = en.size(), m = zh.size();
        // score[i][j] = best total aligning en[0..i) with zh[0..j)
        double[][] dp = new double[n + 1][m + 1];
        byte[][] choice = new byte[n + 1][m + 1]; // 1=match 2=skip en 3=skip zh
        for (int i = 1; i <= n; i++) { dp[i][0] = 0; choice[i][0] = 2; }
        for (int j = 1; j <= m; j++) { dp[0][j] = 0; choice[0][j] = 3; }
        for (int i = 1; i <= n; i++) {
            for (int j = 1; j <= m; j++) {
                double best = dp[i - 1][j]; byte ch = 2;          // skip en i-1
                if (dp[i][j - 1] > best) { best = dp[i][j - 1]; ch = 3; } // skip zh j-1
                double ms = matchScore(en.get(i - 1), zh.get(j - 1));
                if (ms > 0 && dp[i - 1][j - 1] + ms > best) {
                    best = dp[i - 1][j - 1] + ms; ch = 1;
                }
                dp[i][j] = best; choice[i][j] = ch;
            }
        }
        int matched = 0, i = n, j = m;
        while (i > 0 && j > 0) {
            byte ch = choice[i][j];
            if (ch == 1) {
                en.get(i - 1).translation = zh.get(j - 1).text;
                matched++; i--; j--;
            } else if (ch == 2) i--;
            else j--;
        }
        return matched;
    }

    /**
     * Match quality of one en/zh cue pair; <=0 means "do not pair".
     * Overlap is the main signal, start-time distance breaks ties toward
     * the cue that actually starts together (the shift-by-one fix), and
     * a pair with no overlap only counts when starts are within 1.5s.
     * A single zh cue spanning the whole file overlaps everything but
     * its huge duration/start distance keeps its score low, and DP
     * one-to-one matching still uses it at most once.
     */
    private static double matchScore(Cue e, Cue z) {
        long overlap = Math.min(e.endMs, z.endMs) - Math.max(e.startMs, z.startMs);
        long startDiff = Math.abs(e.startMs - z.startMs);
        if (overlap <= 0) {
            return startDiff <= 1500 ? 200 - startDiff / 10.0 : -1;
        }
        double score = overlap - startDiff * 0.8;
        // Penalize zh cues far longer than the en cue (whole-paragraph
        // zh track): they are not this sentence's translation.
        long eDur = Math.max(1, e.endMs - e.startMs);
        long zDur = Math.max(1, z.endMs - z.startMs);
        if (zDur > eDur * 3) score -= (zDur - eDur * 3) * 0.5;
        return score;
    }

    // ---------- v0.23: embedded subtitle tracks ----------
    /** Word-card auto-pronounce default: off (user taps 朗读 when wanted). */
    public static final boolean AUTO_PRONOUNCE_DEFAULT = false;

    /** True for MediaExtractor track mimes that carry subtitle text. */
    public static boolean isSubtitleMime(String mime) {
        if (mime == null) return false;
        String m = mime.toLowerCase(java.util.Locale.ROOT);
        return m.startsWith("text/") || m.contains("subrip") || m.contains("ttml")
            || m.contains("tx3g") || m.contains("mov_text") || m.contains("vtt")
            || m.contains("ssa") || m.contains("ass") || m.contains("srt")
            || m.equals("application/x-media3-cues");
    }

    /**
     * Parse one embedded subtitle sample into a cue. Handles tx3g /
     * mov_text (2-byte big-endian length-prefixed UTF-8, possibly several
     * strings), WebVTT cue payloads, SSA/ASS Dialogue lines or bare ASS
     * text with {\\...} override tags and \\N breaks, SRT text and TTML
     * (tags stripped). Returns null for empty/garbage samples.
     */
    public static Cue parseEmbeddedCue(String mime, byte[] data, int len,
                                       long startMs, long endMs) {
        if (data == null || len <= 0) return null;
        String m = mime == null ? "" : mime.toLowerCase(java.util.Locale.ROOT);
        String text;
        if (m.contains("tx3g") || m.contains("mov_text")
                || m.equals("text/plain") && len > 2
                    && ((data[0] & 0xFF) << 8 | (data[1] & 0xFF)) == len - 2) {
            text = decodeTx3g(data, len);
        } else {
            try {
                text = new String(data, 0, Math.min(len, data.length),
                    java.nio.charset.StandardCharsets.UTF_8);
            } catch (Exception e) { return null; }
        }
        if (m.contains("ssa") || m.contains("ass") || text.startsWith("Dialogue:"))
            text = assDialogueText(text);
        text = cleanEmbeddedText(text);
        if (text.isEmpty() || isGarbageCueText(text)) return null;
        long end = endMs > startMs ? endMs : startMs + 3000;
        return new Cue(startMs, Math.max(end, startMs + 300), text);
    }

    private static String decodeTx3g(byte[] data, int len) {
        StringBuilder sb = new StringBuilder();
        int pos = 0, limit = Math.min(len, data.length);
        while (pos + 2 <= limit) {
            int slen = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
            pos += 2;
            if (slen <= 0 || pos + slen > limit) break;
            if (sb.length() > 0) sb.append('\n');
            sb.append(new String(data, pos, slen,
                java.nio.charset.StandardCharsets.UTF_8));
            pos += slen;
            // trailing style boxes (styl/hlit etc.) are not text: stop when
            // the remainder no longer parses as length-prefixed text
            if (pos + 2 <= limit) {
                int next = ((data[pos] & 0xFF) << 8) | (data[pos + 1] & 0xFF);
                if (next <= 0 || pos + 2 + next > limit) break;
            }
        }
        if (sb.length() == 0 && limit > 0) {
            // not really tx3g: fall back to plain UTF-8
            return new String(data, 0, limit, java.nio.charset.StandardCharsets.UTF_8);
        }
        return sb.toString();
    }

    /** ASS Dialogue line -> text field (10th comma field); bare text passes through. */
    public static String assDialogueText(String line) {
        if (line == null) return "";
        String t = line.trim();
        if (t.startsWith("Dialogue:")) {
            String rest = t.substring("Dialogue:".length());
            int commas = 0;
            for (int i = 0; i < rest.length(); i++) {
                if (rest.charAt(i) == ',' && ++commas == 9)
                    return rest.substring(i + 1);
            }
            return rest;
        }
        return t;
    }

    /** Strip ASS override tags / VTT-TTML markup, normalize line breaks. */
    public static String cleanEmbeddedText(String text) {
        if (text == null) return "";
        String t = text.replace("\uFEFF", "");
        t = t.replaceAll("\\{\\\\[^}]*\\}", "");       // {\pos(..)} etc.
        t = t.replace("\\N", "\n").replace("\\n", "\n").replace("\\h", " ");
        t = t.replaceAll("<[^>]+>", "");               // <i>, <c.class>, TTML spans
        t = t.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ");
        StringBuilder sb = new StringBuilder();
        for (String line : t.split("\n")) {
            String s = line.trim().replaceAll("\\s+", " ");
            if (s.isEmpty()) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(s);
        }
        return sb.toString().trim();
    }

    /**
     * Language of a subtitle track from its text: "zh" when CJK dominates,
     * "en" when Latin dominates, "mixed" for bilingual tracks (both
     * substantial), "" when there is no usable text.
     */
    public static String subtitleLanguage(List<Cue> cues) {
        int cjk = 0, latin = 0, bilingualCues = 0, total = 0;
        if (cues != null) for (Cue q : cues) {
            if (q == null || q.text == null) continue;
            total++;
            int qc = 0, ql = 0;
            for (char c : q.text.toCharArray()) {
                if (c >= 0x4E00 && c <= 0x9FFF) { cjk++; qc++; }
                else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) { latin++; ql++; }
            }
            if (qc >= 2 && ql >= 4) bilingualCues++;
        }
        if (cjk == 0 && latin == 0) return "";
        // Bilingual tracks: most cues carry both scripts (English line +
        // Chinese line), even though Latin chars outnumber CJK chars.
        if (total > 0 && bilingualCues * 2 >= total) return "mixed";
        return cjk * 2 >= latin ? "zh" : "en";
    }

    /**
     * Split a bilingual cue (English line + Chinese line, either order)
     * into [english, chinese]; single-language cues return [text, ""] or
     * ["", text] by dominant script.
     */
    public static String[] splitBilingualCue(String text) {
        if (text == null) return new String[]{"", ""};
        StringBuilder en = new StringBuilder(), zh = new StringBuilder();
        for (String line : text.split("\n")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            int cjk = 0, latin = 0;
            for (char c : s.toCharArray()) {
                if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
                else if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
            }
            StringBuilder dst = cjk > latin ? zh : en;
            if (dst.length() > 0) dst.append(' ');
            dst.append(s);
        }
        return new String[]{en.toString().trim(), zh.toString().trim()};
    }

    // v0.40 playback speeds (audio + video), incl. 2.0x
    public static final float[] SPEEDS = {0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f};
    public static float nextSpeed(float cur) {
        for (int i = 0; i < SPEEDS.length; i++)
            if (Math.abs(SPEEDS[i] - cur) < 0.001f) return SPEEDS[(i + 1) % SPEEDS.length];
        return 1.0f;
    }
    public static float normalizeSpeed(float v) {
        float best = 1.0f, bd = Float.MAX_VALUE;
        for (float sp : SPEEDS) { float d = Math.abs(sp - v); if (d < bd) { bd = d; best = sp; } }
        return best;
    }
    /** v0.40: inline video height cap = 30% of screen, leaving room for cues. */
    public static int videoMaxHeight(int screenH) { return Math.max(80, (int) (screenH * 0.30f)); }

    /** Video surface height for a container width, keeping aspect, capped. */
    public static int videoHeightForWidth(int containerW, int videoW, int videoH,
                                          int maxH, int fallbackH) {
        if (containerW <= 0 || videoW <= 0 || videoH <= 0) return fallbackH;
        long h = (long) containerW * videoH / videoW;
        if (h < 80) h = 80;
        if (maxH > 0 && h > maxH) h = maxH;
        return (int) h;
    }

    /** Clear every cue translation (English text/times untouched). Returns cleared count. */
    public static int clearTranslations(List<Cue> cues) {
        int n = 0;
        if (cues == null) return 0;
        for (Cue q : cues) {
            if (q != null && q.translation != null && !q.translation.trim().isEmpty()) n++;
            if (q != null) q.translation = "";
        }
        return n;
    }

    // ---------- v0.2: library items ----------
    /** group = 分类名 (field name kept for v0.2 data compatibility). */
    public static final String DEFAULT_GROUP = "默认分类";

    public static final class Item {
        public String id = "", title = "", path = "", source = "本地", group = DEFAULT_GROUP;
        public long size = 0, durationMs = 0, dateMs = 0, lastPosMs = 0;
        public long lastPlayedMs = 0; // v0.26: for 最近播放优先 sort
        public int playCount = 0;
        public boolean favorite = false, downloaded = true;
        // v0.3: Baidu cloud registration (empty/0 for local items).
        // path stays empty until the file is downloaded on demand.
        public String cloudPath = "";
        public long cloudFsId = 0;
        public String subEnPath = "", subZhPath = "";
        public long subEnFsId = 0, subZhFsId = 0;
        public boolean isCloud() { return cloudPath != null && !cloudPath.isEmpty(); }
        // v0.41: stream episode (streamUrl = direct audio URL); v0.42 podcast import/preview.
        public String streamUrl = "", coverUrl = "", transcriptUrl = "";
        public String titleZh = ""; // v0.44: cached Chinese title translation
        public boolean isStream() { return streamUrl != null && !streamUrl.isEmpty(); }
    }

    public static String itemsToJson(List<Item> items) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < items.size(); i++) {
            Item it = items.get(i);
            if (i > 0) sb.append(',');
            sb.append('{')
              .append("\"id\":").append(jsonStr(it.id)).append(',')
              .append("\"title\":").append(jsonStr(it.title)).append(',')
              .append("\"path\":").append(jsonStr(it.path)).append(',')
              .append("\"source\":").append(jsonStr(it.source)).append(',')
              .append("\"group\":").append(jsonStr(it.group)).append(',')
              .append("\"size\":").append(it.size).append(',')
              .append("\"durationMs\":").append(it.durationMs).append(',')
              .append("\"dateMs\":").append(it.dateMs).append(',')
              .append("\"lastPosMs\":").append(it.lastPosMs).append(',')
              .append("\"lastPlayedMs\":").append(it.lastPlayedMs).append(',')
              .append("\"playCount\":").append(it.playCount).append(',')
              .append("\"favorite\":").append(it.favorite).append(',')
              .append("\"downloaded\":").append(it.downloaded).append(',')
              .append("\"cloudPath\":").append(jsonStr(it.cloudPath)).append(',')
              .append("\"cloudFsId\":").append(it.cloudFsId).append(',')
              .append("\"subEnPath\":").append(jsonStr(it.subEnPath)).append(',')
              .append("\"subEnFsId\":").append(it.subEnFsId).append(',')
              .append("\"subZhPath\":").append(jsonStr(it.subZhPath)).append(',')
              .append("\"subZhFsId\":").append(it.subZhFsId).append(',')
              .append("\"streamUrl\":").append(jsonStr(it.streamUrl)).append(',')
              .append("\"coverUrl\":").append(jsonStr(it.coverUrl)).append(',')
              .append("\"transcriptUrl\":").append(jsonStr(it.transcriptUrl)).append(',')
              .append("\"titleZh\":").append(jsonStr(it.titleZh))
              .append('}');
        }
        return sb.append(']').toString();
    }

    public static List<Item> itemsFromJson(String json) {
        List<Item> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            for (Object o : asList(parseJson(json))) {
                Map<String, Object> m = asMap(o);
                Item it = new Item();
                it.id = asStr(m.get("id")); it.title = asStr(m.get("title"));
                it.path = asStr(m.get("path")); it.source = asStr(m.get("source"));
                it.group = asStr(m.get("group"));
                if (it.group.isEmpty() || "默认分组".equals(it.group)) it.group = DEFAULT_GROUP;
                if (it.source.isEmpty()) it.source = "本地";
                it.size = (long) asNum(m.get("size"));
                it.durationMs = (long) asNum(m.get("durationMs"));
                it.dateMs = (long) asNum(m.get("dateMs"));
                it.lastPosMs = (long) asNum(m.get("lastPosMs"));
                it.lastPlayedMs = (long) asNum(m.get("lastPlayedMs"));
                it.playCount = (int) asNum(m.get("playCount"));
                it.favorite = Boolean.TRUE.equals(m.get("favorite"));
                it.downloaded = !Boolean.FALSE.equals(m.get("downloaded"));
                // v0.3 fields; absent in v0.2 data -> empty defaults
                it.cloudPath = asStr(m.get("cloudPath"));
                it.cloudFsId = (long) asNum(m.get("cloudFsId"));
                it.subEnPath = asStr(m.get("subEnPath"));
                it.subEnFsId = (long) asNum(m.get("subEnFsId"));
                it.subZhPath = asStr(m.get("subZhPath"));
                it.subZhFsId = (long) asNum(m.get("subZhFsId"));
                it.streamUrl = asStr(m.get("streamUrl"));
                it.coverUrl = asStr(m.get("coverUrl"));
                it.transcriptUrl = asStr(m.get("transcriptUrl"));
                it.titleZh = asStr(m.get("titleZh"));
                if (!it.id.isEmpty()) out.add(it);
            }
        } catch (Exception ignored) {}
        return out;
    }

    public static String jsonStr(String s) {
        if (s == null) s = "";
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            switch (c) {
                case '"': sb.append("\\\""); break;
                case '\\': sb.append("\\\\"); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) sb.append(String.format("\\u%04x", (int) c));
                    else sb.append(c);
            }
        }
        return sb.append('"').toString();
    }

    /** Distinct groups in first-seen order, with 全部 first and 收藏 last. */
    public static List<String> groupsOf(List<Item> items) {
        List<String> out = new ArrayList<>();
        out.add("全部");
        for (Item it : items) if (!out.contains(it.group)) out.add(it.group);
        out.add("收藏");
        return out;
    }

    public static List<Item> filterGroup(List<Item> items, String group) {
        List<Item> out = new ArrayList<>();
        for (Item it : items) {
            if ("全部".equals(group) || it.group.equals(group)
                    || ("收藏".equals(group) && it.favorite)) out.add(it);
        }
        return out;
    }

    // ---------- v0.26: playlist sorting (natural episode order + panel) ----------
    public static final int SORT_RECOMMENDED = 0, SORT_TIME_OLD = 1, SORT_TIME_NEW = 2,
        SORT_TITLE_AZ = 3, SORT_TITLE_ZA = 4, SORT_RECENT = 5;
    public static final String[] SORT_NAMES = {
        "推荐排序", "按时间从旧到新", "按时间从新到旧",
        "按标题A到Z", "按标题Z到A", "最近播放优先"};

    /**
     * Natural title order: digit runs compare by value, so 2 < 10 and
     * 0014 < 0016 regardless of zero padding (plain string order put
     * "Lesson 10" before "Lesson 2" and scattered same-lesson files).
     */
    public static int compareNaturalTitles(String a, String b) {
        String x = a == null ? "" : a, y = b == null ? "" : b;
        int i = 0, j = 0;
        while (i < x.length() && j < y.length()) {
            char cx = x.charAt(i), cy = y.charAt(j);
            if (Character.isDigit(cx) && Character.isDigit(cy)) {
                int i2 = i, j2 = j;
                while (i2 < x.length() && Character.isDigit(x.charAt(i2))) i2++;
                while (j2 < y.length() && Character.isDigit(y.charAt(j2))) j2++;
                String nx = stripLeadingZeros(x.substring(i, i2));
                String ny = stripLeadingZeros(y.substring(j, j2));
                if (nx.length() != ny.length())
                    return Integer.compare(nx.length(), ny.length());
                int c = nx.compareTo(ny);
                if (c != 0) return c;
                i = i2; j = j2;
            } else {
                int c = Character.compare(Character.toLowerCase(cx),
                    Character.toLowerCase(cy));
                if (c != 0) return c;
                i++; j++;
            }
        }
        int c = Integer.compare(x.length() - i, y.length() - j);
        return c != 0 ? c : x.compareToIgnoreCase(y);
    }
    private static String stripLeadingZeros(String s) {
        int i = 0;
        while (i < s.length() - 1 && s.charAt(i) == '0') i++;
        return s.substring(i);
    }

    /** Series key: letters before the first digit run ("englishpod_0014dg" -> "englishpod"). */
    public static String titleSeriesKey(String title) {
        if (title == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < title.length(); i++) {
            char c = title.charAt(i);
            if (Character.isDigit(c)) break;
            if (Character.isLetter(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString();
    }

    /** Same-lesson type order: dialogue first, then practice/review parts. */
    public static int suffixRank(String suffix) {
        if (suffix == null) return 20;
        switch (suffix) {
            case "dg": return 0;   // dialogue 对话
            case "pb": return 1;   // practice 练习
            case "rv": return 2;   // review 复习
            case "pr": return 3;
            case "": return 4;     // plain / video edition of the lesson
            default: return 10;
        }
    }

    /**
     * Recommended order (v0.27): a strict total order by key tuple —
     * numbered before unnumbered, lesson number ascending, same lesson
     * grouped dg -> pb -> rv -> pr -> plain/other suffixes, then series
     * key, natural title, date, id. v0.26 compared series prefix first
     * but fell back to number when a prefix was empty ("001. ..."), and
     * "englishpod_B0003pr" got series "englishpodb" vs "englishpod":
     * A(englishpod_0100dg) < B(englishpod_B0001pr) by series, B < C
     * ("050. ...") by number, C < A by number — a cycle. TimSort with
     * an inconsistent comparator scrambles the whole 1094-item list
     * (same-number files scattered, numbers jumping). The tuple below
     * cannot cycle: every key is compared in the same fixed order.
     */
    public static int compareRecommended(Item a, Item b) {
        long na = itemNumber(a.title), nb = itemNumber(b.title);
        int c = Boolean.compare(na < 0, nb < 0); // unnumbered last
        if (c != 0) return c;
        if (na >= 0) {
            c = Long.compare(na, nb);
            if (c != 0) return c;
            String sa = titleSuffix(a.title), sb = titleSuffix(b.title);
            c = Integer.compare(suffixRank(sa), suffixRank(sb));
            if (c != 0) return c;
            c = sa.compareTo(sb);
            if (c != 0) return c;
        }
        c = titleSeriesKey(a.title).compareTo(titleSeriesKey(b.title));
        if (c != 0) return c;
        c = compareNaturalTitles(a.title, b.title);
        if (c != 0) return c;
        c = Long.compare(a.dateMs, b.dateMs);
        return c != 0 ? c : a.id.compareTo(b.id);
    }

    /** Comparator for a sort mode; every mode ends in a stable tiebreak. */
    public static int compareBySortMode(Item a, Item b, int sortMode) {
        int c;
        switch (sortMode) {
            case SORT_TIME_OLD:
                c = Long.compare(a.dateMs, b.dateMs);
                return c != 0 ? c : compareRecommended(a, b);
            case SORT_TIME_NEW:
                c = Long.compare(b.dateMs, a.dateMs);
                return c != 0 ? c : compareRecommended(a, b);
            case SORT_TITLE_AZ:
                c = a.title.compareToIgnoreCase(b.title);
                return c != 0 ? c : compareRecommended(a, b);
            case SORT_TITLE_ZA:
                c = b.title.compareToIgnoreCase(a.title);
                return c != 0 ? c : compareRecommended(a, b);
            case SORT_RECENT:
                c = Long.compare(b.lastPlayedMs, a.lastPlayedMs);
                if (c != 0) return c;
                c = Integer.compare(b.playCount, a.playCount);
                if (c != 0) return c;
                c = Long.compare(b.dateMs, a.dateMs);
                return c != 0 ? c : compareRecommended(a, b);
            default:
                return compareRecommended(a, b);
        }
    }

    /** Sort a copy by sortMode (see SORT_* constants). */
    public static List<Item> sortItems(List<Item> items, int sortMode) {
        List<Item> out = new ArrayList<>(items);
        out.sort((a, b) -> compareBySortMode(a, b, sortMode));
        return out;
    }

    /** One quick-jump range chip: label + index into the visible list. */
    public static final class RangeSeg {
        public String label = "";
        public int startIndex = 0, count = 0;
    }

    /**
     * Range segments for the sort panel (1~40 / 41~80 ...). When most
     * items carry an episode number, segments follow the number ranges;
     * otherwise they chunk the visible list every `per` items. startIndex
     * points into the given (already sorted/filtered) list.
     */
    public static List<RangeSeg> rangeSegments(List<Item> visible, int per) {
        List<RangeSeg> out = new ArrayList<>();
        if (visible == null || visible.isEmpty() || per <= 0) return out;
        int numbered = 0;
        long min = Long.MAX_VALUE, max = Long.MIN_VALUE;
        for (Item it : visible) {
            long n = itemNumber(it.title);
            if (n >= 0) { numbered++; min = Math.min(min, n); max = Math.max(max, n); }
        }
        if (numbered >= visible.size() * 4 / 5 && max - min >= per) {
            long first = (min / per) * per + (min % per == 0 ? 1 - per : 1);
            if (first < 0) first = 0;
            for (long lo = first; lo <= max; lo += per) {
                long hi = lo + per - 1;
                RangeSeg seg = new RangeSeg();
                seg.label = lo + "~" + Math.min(hi, max);
                seg.startIndex = -1;
                for (int i = 0; i < visible.size(); i++) {
                    long n = itemNumber(visible.get(i).title);
                    if (n >= lo && n <= hi) {
                        if (seg.startIndex < 0) seg.startIndex = i;
                        seg.count++;
                    }
                }
                if (seg.count > 0) out.add(seg);
            }
            if (!out.isEmpty()) return out;
        }
        for (int i = 0; i < visible.size(); i += per) {
            RangeSeg seg = new RangeSeg();
            seg.startIndex = i;
            seg.count = Math.min(per, visible.size() - i);
            seg.label = (i + 1) + "~" + (i + seg.count);
            out.add(seg);
        }
        return out;
    }

    // ---------- v0.2: chapters & play modes ----------
    public static final class Chapter {
        public int index, fromCue, toCue; // inclusive cue range
        public long startMs, endMs;
        public String label() { return "第" + (index + 1) + "章 " + fmtClock(startMs) + "–" + fmtClock(endMs); }
    }

    /** Split cues into chapters of at most cuesPerChapter sentences (<=0 means one chapter). */
    public static List<Chapter> splitByCount(List<Cue> cues, int cuesPerChapter) {
        List<Chapter> out = new ArrayList<>();
        if (cues.isEmpty()) return out;
        int n = cuesPerChapter <= 0 ? cues.size() : cuesPerChapter;
        for (int i = 0; i < cues.size(); i += n) {
            Chapter ch = new Chapter();
            ch.index = out.size(); ch.fromCue = i;
            ch.toCue = Math.min(cues.size() - 1, i + n - 1);
            ch.startMs = cues.get(ch.fromCue).startMs;
            ch.endMs = cues.get(ch.toCue).endMs;
            out.add(ch);
        }
        return out;
    }

    /** Split cues into chapters of at most minutes each, breaking on cue boundaries. */
    public static List<Chapter> splitByMinutes(List<Cue> cues, int minutes) {
        List<Chapter> out = new ArrayList<>();
        if (cues.isEmpty()) return out;
        long span = Math.max(1, minutes) * 60000L;
        int from = 0;
        while (from < cues.size()) {
            long limit = cues.get(from).startMs + span;
            int to = from;
            while (to + 1 < cues.size() && cues.get(to + 1).startMs < limit) to++;
            Chapter ch = new Chapter();
            ch.index = out.size(); ch.fromCue = from; ch.toCue = to;
            ch.startMs = cues.get(from).startMs; ch.endMs = cues.get(to).endMs;
            out.add(ch);
            from = to + 1;
        }
        return out;
    }

    public static final int MODE_SEQUENCE = 0, MODE_LOOP_ONE = 1, MODE_SHUFFLE = 2;

    /** Next track index after current finishes; -1 = stop. rand01 in [0,1) for shuffle. */
    public static int nextTrack(int current, int count, int mode, double rand01) {
        if (count <= 0) return -1;
        if (mode == MODE_LOOP_ONE) return Math.max(0, Math.min(current, count - 1));
        if (mode == MODE_SHUFFLE) {
            if (count == 1) return 0;
            int n = (int) (rand01 * (count - 1));
            if (n >= current) n++;
            return Math.min(n, count - 1);
        }
        return current + 1 < count ? current + 1 : -1;
    }

    // ---------- v0.2: text stats ----------
    public static List<String> wordsOf(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String raw : text.split("\\s+")) {
            String w = raw.replaceAll("^[^A-Za-z']+|[^A-Za-z']+$", "");
            if (!w.isEmpty()) out.add(w);
        }
        return out;
    }
    public static int totalWords(List<Cue> cues) {
        int n = 0; for (Cue q : cues) n += wordsOf(q.text).size(); return n;
    }
    public static int uniqueWords(List<Cue> cues) {
        java.util.Set<String> s = new java.util.HashSet<>();
        for (Cue q : cues) for (String w : wordsOf(q.text)) s.add(w.toLowerCase(java.util.Locale.US));
        return s.size();
    }
    /** Words per minute over the cue span; 0 when unknown. */
    public static int wordsPerMinute(List<Cue> cues) {
        if (cues.isEmpty()) return 0;
        long span = cues.get(cues.size() - 1).endMs - cues.get(0).startMs;
        if (span <= 0) return 0;
        return (int) Math.round(totalWords(cues) * 60000.0 / span);
    }

    public static String fmtSize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.1f KB", bytes / 1024.0);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
    }
    public static String fmtDate(long ms) {
        if (ms <= 0) return "";
        return new java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(new java.util.Date(ms));
    }

    // ---------- v0.2: AI chat (translation / sentence analysis) ----------
    public static String chatRequestJson(String model, String system, String user) {
        return "{\"model\":" + jsonStr(model) + ",\"messages\":["
            + "{\"role\":\"system\",\"content\":" + jsonStr(system) + "},"
            + "{\"role\":\"user\",\"content\":" + jsonStr(user) + "}],\"temperature\":0.2}";
    }
    public static String parseChatContent(String body) {
        if (body == null) return "";
        try {
            Map<String, Object> root = asMap(parseJson(body));
            List<Object> choices = asList(root.get("choices"));
            if (!choices.isEmpty()) {
                Map<String, Object> msg = asMap(asMap(choices.get(0)).get("message"));
                String c = asStr(msg.get("content")).trim();
                if (!c.isEmpty()) return c;
            }
            Map<String, Object> err = asMap(root.get("error"));
            if (!err.isEmpty()) return "接口错误：" + asStr(err.get("message"));
        } catch (Exception ignored) {}
        return "";
    }
    /** Parse numbered translation lines like "1. 你好" / "1、你好" into index->text.
     *  Tolerates markdown fences/bold/bullets and wrapped continuation lines. */
    public static Map<Integer, String> parseNumberedLines(String content) {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (content == null) return out;
        Integer last = null;
        for (String raw : content.split("\n")) {
            String line = raw.trim()
                .replaceAll("^```[A-Za-z]*$", "")
                .replaceAll("^[\\-*•]\\s+", "")
                .replaceAll("^\\*\\*(\\d+)\\s*([.、:：)])\\*\\*\\s*", "$1$2 ")
                .replaceAll("^\\*\\*(\\d+\\s*[.、:：)])\\s*", "$1 ");
            if (line.isEmpty()) continue;
            Matcher m = Pattern.compile("^(\\d+)\\s*[.、:：)]\\s*(.+)$").matcher(line);
            if (m.find()) {
                last = Integer.parseInt(m.group(1));
                String text = m.group(2).trim().replaceAll("^\\*\\*|\\*\\*$", "").trim();
                if (!text.isEmpty()) out.put(last, text);
            } else if (last != null && out.containsKey(last)) {
                // wrapped translation line: append to the previous numbered entry
                out.put(last, out.get(last) + line);
            }
        }
        return out;
    }

    // ---------- v0.6: batched subtitle translation ----------
    // v0.18: smaller batches (15) run 3-way concurrently for speed; a 429
    // backs off exponentially and serializes later batches so free-tier
    // rate limits (e.g. SiliconFlow) are not hammered.
    public static final int TRANSLATE_BATCH = 15;
    public static final int TRANSLATE_CONCURRENCY = 3;
    public static final int TRANSLATE_FALLBACK_CONCURRENCY = 2;

    /** How many batch requests may run at once (1 once rate-limited). */
    public static int translateConcurrency(int batchCount, boolean rateLimited) {
        if (batchCount <= 0) return 0;
        if (rateLimited) return 1;
        return Math.min(TRANSLATE_CONCURRENCY, batchCount);
    }
    /** 429 backoff before retry number attempt (0-based): 2s, 5s, then 10s cap. */
    public static long translateBackoffMs(int attempt) {
        if (attempt <= 0) return 2000;
        if (attempt == 1) return 5000;
        return 10000;
    }
    /** Auth/address errors fail every batch the same way: abort early. */
    public static boolean aiErrorIsFatal(String message) {
        if (message == null) return false;
        return message.contains("401") || message.contains("403")
            || message.contains("404") || message.contains("FreeTierOnly")
            || message.contains("AllocationQuota") || message.contains("免费额度已用完");
    }

    /** Indexes of cues that still have no Chinese translation (existing ones are kept). */
    public static List<Integer> missingTranslationIndexes(List<Cue> cues) {
        List<Integer> out = new ArrayList<>();
        if (cues == null) return out;
        for (int i = 0; i < cues.size(); i++) {
            Cue q = cues.get(i);
            if (cueNeedsTranslation(q)) out.add(i); // v0.22: never translate "。"
        }
        return out;
    }

    /** Split indexes into batches (default 15) for concurrent translation. */
    public static List<List<Integer>> translationBatches(List<Integer> indexes, int batchSize) {
        List<List<Integer>> out = new ArrayList<>();
        if (indexes == null || indexes.isEmpty()) return out;
        int n = batchSize > 0 ? batchSize : TRANSLATE_BATCH;
        for (int i = 0; i < indexes.size(); i += n)
            out.add(new ArrayList<>(indexes.subList(i, Math.min(indexes.size(), i + n))));
        return out;
    }

    /** True for dedicated translation models (e.g. Hunyuan-MT) that tend to
     *  translate any instruction text they are given, so they get a minimal
     *  prompt: numbered source lines only, no instructions in the body. */
    public static boolean isTranslationOnlyModel(String model) {
        if (model == null) return false;
        String m = model.trim().toLowerCase(java.util.Locale.US);
        return m.contains("hunyuan-mt") || m.contains("-mt-") || m.endsWith("-mt");
    }
    public static String batchTranslateSystem() { return batchTranslateSystem(""); }
    public static String batchTranslateSystem(String model) {
        if (isTranslationOnlyModel(model))
            return "把英文翻译成中文。保留每行开头的编号，逐行输出译文。";
        return "你是英中字幕翻译。用户消息中 <<<待译开始>>> 与 <<<待译结束>>> 之间"
            + "是带编号的英文句子，逐句翻译成自然的中文；标记之外没有任何待译内容，"
            + "不要翻译或复述本指令。严格按编号逐行输出，格式「序号. 译文」，"
            + "总行数与输入完全一致；每一行只能翻译对应编号的那一句，"
            + "不要合并多句成整段，绝不要在每一行重复整段译文，"
            + "不要拆分、跳过或新增句子，不要解释，不要输出英文原文。"
            + "编号可能不连续，必须原样保留每行编号，禁止重新编号；"
            + "即使某句很短或无意义，也要为它单独输出一行对应译文，"
            + "绝不能把下一句的译文写到这一句的编号下。";
    }

    /** Single-sentence fallback prompt (batch alignment failed / re-translate one cue). */
    public static String singleTranslateSystem() { return singleTranslateSystem(""); }
    public static String singleTranslateSystem(String model) {
        if (isTranslationOnlyModel(model)) return "把英文翻译成中文。只输出译文。";
        return "你是英中字幕翻译。只把用户给的这一句英文翻译成自然的中文，"
            + "只输出这一句的译文，不要解释，不要输出英文原文，不要补充其他句子，"
            + "不要复述本指令。";
    }

    /** Numbered prompt using global cue numbers (index+1) so replies can be validated. */
    public static String batchTranslateUser(List<Cue> cues, List<Integer> indexes) {
        return batchTranslateUser(cues, indexes, "");
    }
    /**
     * Numbered source lines only. v0.22: the old header ("共N句，请按相同
     * 编号逐行返回中文译文…") was itself translated/echoed back as the
     * first cue's "translation" when the first cue was pure punctuation.
     * Instructions now live in the system prompt; the body is just the
     * numbered sentences between markers (no markers at all for MT models).
     */
    public static String batchTranslateUser(List<Cue> cues, List<Integer> indexes,
                                            String model) {
        StringBuilder sb = new StringBuilder();
        boolean mt = isTranslationOnlyModel(model);
        if (!mt) sb.append("<<<待译开始>>>\n");
        for (int idx : indexes) {
            String text = cues.get(idx).text == null ? "" : cues.get(idx).text.replaceAll("\\s+", " ").trim();
            sb.append(idx + 1).append(". ").append(text).append('\n');
        }
        if (!mt) sb.append("<<<待译结束>>>");
        return sb.toString();
    }
    /**
     * v0.22: true when a "translation" is actually the prompt echoed back
     * (model translated the instructions instead of the sentences).
     */
    public static boolean translationLooksLikePromptEcho(String chinese) {
        if (chinese == null) return false;
        String t = chinese.replaceAll("\\s+", "");
        if (t.contains("逐行返回") || t.contains("按相同编号")
                || t.contains("按照相同的编号") || t.contains("每行只译")
                || t.contains("不要合并成整段") || t.contains("待译开始")
                || t.contains("待译结束")) return true;
        return t.matches(".*共有\\d+句.*") && t.contains("译文");
    }

    /**
     * True when a translation is implausibly long for its English sentence —
     * the classic symptom of the model returning the whole paragraph for
     * every numbered line (e.g. a 3-word cue with a 100+ character Chinese
     * "translation" covering the full dialogue).
     */
    public static boolean translationLooksMisaligned(String english, String chinese) {
        if (chinese == null) return false;
        if (translationLooksLikePromptEcho(chinese)) return true; // v0.22
        String zh = chinese.replaceAll("\\s+", "");
        if (zh.isEmpty()) return false;
        int words = Math.max(1, wordCount(english));
        if (zh.length() > Math.max(60, words * 12)) return true;
        int zhSentences = 0;
        for (int i = 0; i < zh.length(); i++) {
            char c = zh.charAt(i);
            if (c == '。' || c == '！' || c == '？') zhSentences++;
        }
        int enSentences = 0;
        String en = english == null ? "" : english;
        for (int i = 0; i < en.length(); i++) {
            char c = en.charAt(i);
            if (c == '.' || c == '!' || c == '?') enSentences++;
        }
        return zhSentences >= Math.max(3, enSentences + 3) && zh.length() > 40;
    }

    /**
     * Length-plausibility penalty of a Chinese translation for an English
     * cue: 0 = typical length (~2.2 zh chars per English word), larger =
     * implausibly long/short. Used only to compare alignment hypotheses
     * (current vs shifted-by-one), never as an absolute reject on its own.
     */
    static double translationLengthPenalty(String english, String chinese) {
        int words = Math.max(1, wordCount(english));
        int zh = chinese == null ? 0 : chinese.replaceAll("\\s+", "").length();
        double expected = words * 2.2 + 2;
        return Math.abs(Math.log((zh + 1.0) / expected));
    }

    /**
     * v0.28: true when a numbered batch reply looks shifted up by one —
     * the model skipped/merged a meaningless cue (intro-music "The.")
     * and renumbered, so line k actually translates cue k+1. Evidence:
     * at least two requested lines whose length fits the NEXT cue far
     * better than their own, or a fragment/filler first cue carrying a
     * long translation that fits the next cue. Such a batch is rejected
     * wholesale so the caller falls back to per-sentence translation
     * instead of writing shifted translations (B0001pr regression).
     */
    public static boolean batchLooksShifted(List<Cue> cues,
            Map<Integer, String> lines, List<Integer> allowedIndexes) {
        if (cues == null || lines == null || allowedIndexes == null
                || allowedIndexes.size() < 3) return false;
        int evidence = 0;
        for (int idx : allowedIndexes) {
            if (idx < 0 || idx + 1 >= cues.size()) continue;
            String text = lines.get(idx + 1);
            if (text == null || text.trim().isEmpty()) continue;
            double own = translationLengthPenalty(cues.get(idx).text, text);
            double next = translationLengthPenalty(cues.get(idx + 1).text, text);
            int zhLen = text.replaceAll("\\s+", "").length();
            boolean fragmentHead = isFragmentCue(cues.get(idx))
                || isHallucinationFillerCue(cues.get(idx));
            if (fragmentHead && zhLen >= 8 && next + 0.5 < own) return true;
            if (own > 1.0 && next + 0.7 < own) evidence++;
        }
        return evidence >= 2;
    }

    /**
     * Filter a numbered batch reply down to trustworthy lines: only requested
     * indexes, no implausibly long lines, and no long text repeated verbatim
     * for several different sentences. Rejected lines stay missing so the
     * caller can retry them one sentence at a time.
     */
    public static Map<Integer, String> validateBatchTranslations(List<Cue> cues,
            Map<Integer, String> lines, List<Integer> allowedIndexes) {
        Map<Integer, String> out = new LinkedHashMap<>();
        if (cues == null || lines == null || allowedIndexes == null) return out;
        // v0.28: a shifted batch writes plausible-looking but wrong
        // translations; reject it all and let per-sentence fallback run.
        if (batchLooksShifted(cues, lines, allowedIndexes)) return out;
        java.util.Set<Integer> allowed = new java.util.HashSet<>(allowedIndexes);
        Map<String, Integer> dupCount = new java.util.HashMap<>();
        for (Map.Entry<Integer, String> e : lines.entrySet()) {
            int idx = e.getKey() - 1;
            if (!allowed.contains(idx) || idx < 0 || idx >= cues.size()) continue;
            String text = e.getValue() == null ? "" : e.getValue().trim();
            if (text.isEmpty()) continue;
            String norm = text.replaceAll("\\s+", "");
            dupCount.put(norm, dupCount.containsKey(norm) ? dupCount.get(norm) + 1 : 1);
        }
        for (Map.Entry<Integer, String> e : lines.entrySet()) {
            int idx = e.getKey() - 1;
            if (!allowed.contains(idx) || idx < 0 || idx >= cues.size()) continue;
            String text = e.getValue() == null ? "" : e.getValue().trim();
            if (text.isEmpty()) continue;
            if (translationLooksMisaligned(cues.get(idx).text, text)) continue;
            String norm = text.replaceAll("\\s+", "");
            Integer dup = dupCount.get(norm);
            if (dup != null && dup >= 2 && norm.length() > 30) continue; // whole paragraph repeated
            out.put(e.getKey(), text);
        }
        return out;
    }

    /**
     * Apply one sentence's translation after the same misalignment check.
     * force=true overwrites an existing translation (single-cue re-translate).
     */
    public static boolean applySingleTranslation(List<Cue> cues, int idx, String text, boolean force) {
        if (cues == null || idx < 0 || idx >= cues.size()) return false;
        String t = text == null ? "" : text.trim();
        if (t.isEmpty()) return false;
        Cue q = cues.get(idx);
        if (!force && q.translation != null && !q.translation.trim().isEmpty()) return false;
        if (translationLooksMisaligned(q.text, t)) return false;
        q.translation = t;
        return true;
    }


    // ---------- v0.34: single-cue re-recognize / manual edit ----------
    /**
     * Audio clip range for re-recognizing one cue: cue span widened by
     * padMs each side (a truncated last word like "English Po." needs the
     * tail), but never into the neighbouring cues' spans — the pad stops
     * at the midpoint of the gap so prev/next speech is not pulled in.
     * Returns {clipStartMs, clipEndMs}; durationMs<=0 = unknown.
     */
    public static long[] cueClipRange(List<Cue> cues, int idx, long padMs, long durationMs) {
        Cue q = cues.get(idx);
        long start = Math.max(0, q.startMs - padMs);
        long end = q.endMs + padMs;
        if (idx > 0) {
            long prevEnd = cues.get(idx - 1).endMs;
            if (prevEnd < q.startMs) start = Math.max(start, (prevEnd + q.startMs) / 2);
            else start = Math.max(start, Math.min(prevEnd, q.startMs));
        }
        if (idx + 1 < cues.size()) {
            long nextStart = cues.get(idx + 1).startMs;
            if (nextStart > q.endMs) end = Math.min(end, (q.endMs + nextStart) / 2);
            else end = Math.min(end, Math.max(nextStart, q.endMs));
        }
        if (durationMs > 0) end = Math.min(end, durationMs);
        if (end <= start) end = start + Math.max(200, q.endMs - q.startMs);
        return new long[]{start, end};
    }

    /**
     * Replace cue idx with freshly recognized cues (times relative to the
     * clip start). Recognized cues are re-segmented one sentence per cue
     * (a merged multi-sentence cue splits back apart), shifted to absolute
     * time, and clamped inside the neighbours' bounds so ordering and
     * one-to-one translation alignment survive. Translations are cleared
     * (caller re-translates). Returns the new cues, or null when nothing
     * usable was recognized (original cue untouched).
     */
    public static List<Cue> replaceCueWithRecognized(List<Cue> cues, int idx,
            List<Cue> recognized, long clipStartMs) {
        if (cues == null || idx < 0 || idx >= cues.size()
                || recognized == null || recognized.isEmpty()) return null;
        List<Cue> abs = new ArrayList<>();
        for (Cue r : recognized) {
            if (r == null || r.text == null || r.text.trim().isEmpty()) continue;
            abs.add(new Cue(clipStartMs + Math.max(0, r.startMs),
                clipStartMs + Math.max(r.endMs, r.startMs + 200), r.text.trim()));
        }
        if (abs.isEmpty()) return null;
        List<Cue> seg = resegmentCues(filterTranscriptionCues(abs)).cues;
        if (seg.isEmpty()) return null;
        long lo = idx > 0 ? cues.get(idx - 1).endMs : 0;
        long hi = idx + 1 < cues.size() ? cues.get(idx + 1).startMs : Long.MAX_VALUE;
        Cue orig = cues.get(idx);
        // keep the replacement inside the original neighbourhood
        lo = Math.min(lo, orig.startMs);
        if (hi != Long.MAX_VALUE) hi = Math.max(hi, orig.endMs);
        long cursor = lo;
        for (Cue s : seg) {
            s.startMs = Math.max(cursor, Math.min(s.startMs, hi - 200));
            if (s.startMs < lo) s.startMs = lo;
            s.endMs = Math.max(s.startMs + 200, Math.min(s.endMs, hi));
            if (s.endMs > hi) s.endMs = hi;
            if (s.endMs <= s.startMs) s.endMs = s.startMs + 200;
            s.translation = "";
            cursor = s.endMs;
        }
        cues.remove(idx);
        cues.addAll(idx, seg);
        return seg;
    }

    /**
     * Labels for the per-cue fix menu, in tap order. Kept in Core so a
     * self-test can assert all five actions exist: v0.34 shipped the menu
     * via AlertDialog.setMessage()+setItems(), and Android shows only the
     * message in that combination, so the five actions never appeared.
     */
    public static String[] cueFixMenuLabels(boolean offline, boolean hasNext) {
        return new String[]{
            "\uD83C\uDF99 重新识别本句（" + (offline ? "离线" : "云端 AI") + "）",
            "✎ 手动修正字幕和译文",
            "↻ 重新翻译本句",
            "✂ 拆分本句",
            hasNext ? "⇥ 合并下一句" : "⇥ 合并下一句（已是最后一句）",
        };
    }

    /** Manual edit of one cue; empty English is rejected. Returns success. */
    public static boolean editCue(List<Cue> cues, int idx, String en, String zh) {
        if (cues == null || idx < 0 || idx >= cues.size()) return false;
        String e = en == null ? "" : en.trim();
        if (e.isEmpty()) return false;
        Cue q = cues.get(idx);
        q.text = e;
        q.translation = zh == null ? "" : zh.trim();
        return true;
    }

    /**
     * Split cue idx into two cues with the given texts; the time span is
     * divided by English word count. Both halves must be non-empty.
     */
    public static boolean splitCue(List<Cue> cues, int idx,
            String en1, String zh1, String en2, String zh2) {
        if (cues == null || idx < 0 || idx >= cues.size()) return false;
        String a = en1 == null ? "" : en1.trim();
        String b = en2 == null ? "" : en2.trim();
        if (a.isEmpty() || b.isEmpty()) return false;
        Cue q = cues.get(idx);
        long dur = Math.max(400, q.endMs - q.startMs);
        int wa = Math.max(1, wordCount(a)), wb = Math.max(1, wordCount(b));
        long mid = q.startMs + dur * wa / (wa + wb);
        mid = Math.max(q.startMs + 200, Math.min(mid, q.startMs + dur - 200));
        Cue first = new Cue(q.startMs, mid, a);
        first.translation = zh1 == null ? "" : zh1.trim();
        Cue second = new Cue(mid, q.startMs + dur, b);
        second.translation = zh2 == null ? "" : zh2.trim();
        cues.remove(idx);
        cues.add(idx, second);
        cues.add(idx, first);
        return true;
    }

    /** Merge cue idx with the next cue (text joined, span extended). */
    public static boolean mergeCueWithNext(List<Cue> cues, int idx) {
        if (cues == null || idx < 0 || idx + 1 >= cues.size()) return false;
        Cue q = cues.get(idx), n = cues.get(idx + 1);
        q.text = (q.text.trim() + " " + n.text.trim()).trim();
        String a = q.translation == null ? "" : q.translation.trim();
        String b = n.translation == null ? "" : n.translation.trim();
        q.translation = a.isEmpty() ? b : (b.isEmpty() ? a : a + b);
        q.endMs = Math.max(q.endMs, n.endMs);
        cues.remove(idx + 1);
        return true;
    }

    /** Suggested split point (char index) near the middle sentence/clause
     *  boundary of a merged cue, or -1 when no good boundary exists. */
    public static int suggestSplitIndex(String text) {
        if (text == null) return -1;
        String t = text.trim();
        int best = -1, bestDist = Integer.MAX_VALUE;
        for (int i = 1; i < t.length() - 1; i++) {
            char c = t.charAt(i);
            if ((c == '.' || c == '?' || c == '!' || c == ',') && t.charAt(i + 1) == ' ') {
                int dist = Math.abs(i - t.length() / 2);
                // sentence boundaries beat commas at similar distance
                if (c == ',') dist += t.length() / 4;
                if (dist < bestDist) { bestDist = dist; best = i + 1; }
            }
        }
        return best;
    }

    /**
     * Apply numbered translations only to the requested indexes whose translation
     * is still empty. Out-of-range / unrequested numbers are ignored (misalignment
     * guard); existing translations are never overwritten. Returns applied count.
     */
    public static int applyNumberedTranslations(List<Cue> cues, Map<Integer, String> lines,
                                                List<Integer> allowedIndexes) {
        if (cues == null || lines == null || allowedIndexes == null) return 0;
        java.util.Set<Integer> allowed = new java.util.HashSet<>(allowedIndexes);
        Map<Integer, String> valid = validateBatchTranslations(cues, lines, allowedIndexes);
        int applied = 0;
        for (Map.Entry<Integer, String> e : valid.entrySet()) {
            int idx = e.getKey() - 1;
            if (!allowed.contains(idx) || idx < 0 || idx >= cues.size()) continue;
            Cue q = cues.get(idx);
            if (q.translation != null && !q.translation.trim().isEmpty()) continue;
            String text = e.getValue() == null ? "" : e.getValue().trim();
            if (text.isEmpty()) continue;
            q.translation = text;
            applied++;
        }
        return applied;
    }

    /**
     * v0.28: repair already-saved subtitles whose translations shifted up
     * by one because a hallucinated first cue ("The." from intro music)
     * occupied a line (englishpod_B0001pr). Conservative detection, ALL
     * must hold: >=4 cues; first cue is a fragment/filler; its translation
     * is implausibly long for it; the first translations fit the NEXT cue
     * far better than their own (length-penalty comparison). Normal
     * subtitles (real short first sentence with a short translation) are
     * never touched. The shift may cover only the first translation batch
     * (later batches aligned correctly), so the boundary is detected via
     * the adjacent near-duplicate translation the per-sentence fallback
     * leaves at the batch end; only the shifted prefix moves, the duplicate at
     * the boundary is dropped, and everything after stays untouched. With
     * no boundary the whole list shifts and the stray last translation is
     * discarded. Mutates cues (removes the hallucinated
     * first cue); returns true when a repair was applied. Callers must not
     * apply this to imported/embedded external subtitles.
     */
    /** Character-bigram Jaccard similarity of two Chinese strings (0..1). */
    static double zhSimilarity(String a, String b) {
        String x = a == null ? "" : a.replaceAll("[\\s，。！？、；：「」『』（）]", "");
        String y = b == null ? "" : b.replaceAll("[\\s，。！？、；：「」『』（）]", "");
        if (x.isEmpty() || y.isEmpty()) return 0;
        if (x.equals(y)) return 1;
        java.util.Set<String> gx = new java.util.HashSet<>(), gy = new java.util.HashSet<>();
        for (int i = 0; i + 1 < x.length(); i++) gx.add(x.substring(i, i + 2));
        for (int i = 0; i + 1 < y.length(); i++) gy.add(y.substring(i, i + 2));
        if (gx.isEmpty() || gy.isEmpty()) return 0;
        int inter = 0;
        for (String g : gx) if (gy.contains(g)) inter++;
        return (double) inter / (gx.size() + gy.size() - inter);
    }

    public static boolean repairShiftedTranslations(List<Cue> cues) {
        if (cues == null || cues.size() < 4) return false;
        Cue first = cues.get(0);
        if (!isFragmentCue(first) && !isHallucinationFillerCue(first)) return false;
        String t0 = first.translation == null ? "" : first.translation.trim();
        int t0Len = t0.replaceAll("\\s+", "").length();
        if (t0Len < 8 || t0Len <= Math.max(8, wordCount(first.text) * 6)) return false;
        // first four translations must exist to judge alignment
        for (int i = 0; i < 4; i++) {
            String t = cues.get(i).translation;
            if (t == null || t.trim().isEmpty()) return false;
        }
        double cur = 0, shifted = 0;
        for (int i = 0; i < 3; i++) {
            String t = cues.get(i).translation;
            cur += translationLengthPenalty(cues.get(i).text, t);
            shifted += translationLengthPenalty(cues.get(i + 1).text, t);
        }
        if (!(shifted < cur * 0.55 && cur - shifted > 1.0)) return false;
        int n = cues.size();
        // Boundary: when only the first batch shifted, the batch's last
        // cue was filled by per-sentence fallback with its CORRECT
        // translation, duplicating the shifted translation above it.
        // Adjacent near-duplicate translations are that boundary marker
        // (length alone is too noisy to locate it safely).
        int boundary = -1;
        for (int i = 3; i + 1 < n; i++) {
            String a = cues.get(i).translation, b = cues.get(i + 1).translation;
            if (a == null || b == null || a.trim().isEmpty() || b.trim().isEmpty())
                continue;
            if (zhSimilarity(a, b) > 0.6) { boundary = i + 1; break; }
        }
        List<String> old = new ArrayList<>();
        for (Cue q : cues) old.add(q.translation == null ? "" : q.translation);
        cues.remove(0);
        if (boundary < 0) {
            // whole list shifted: old t_i belongs to old cue i+1
            for (int i = 0; i < cues.size(); i++)
                cues.get(i).translation = i < old.size() ? old.get(i) : "";
            // old last translation belonged to a nonexistent next cue
            // (or duplicates the fallback) and is discarded; the new last
            // cue correctly receives old t_{n-2}.
        } else {
            // prefix shifted up to old cue boundary-1; old t_{boundary-1}
            // is the per-sentence fallback duplicate and is dropped;
            // cues from old boundary on keep their own translations.
            for (int i = 0; i < boundary - 1 && i < cues.size(); i++)
                cues.get(i).translation = old.get(i);
            // cues.get(boundary-1) is old cue boundary: already correct
        }
        return true;
    }

    /** Requested indexes that are still untranslated after a batch reply. */
    public static List<Integer> stillMissing(List<Cue> cues, List<Integer> indexes) {
        List<Integer> out = new ArrayList<>();
        for (int idx : indexes) {
            if (idx < 0 || idx >= cues.size()) continue;
            String t = cues.get(idx).translation;
            if (t == null || t.trim().isEmpty()) out.add(idx);
        }
        return out;
    }

    // ---------- v0.4: tap-to-translate ----------
    /** Stable cache key for a word in a specific sentence (FNV-1a over normalized text). */
    public static String translationCacheKey(String word, String sentence) {
        String norm = (word == null ? "" : word.trim().toLowerCase())
            + "\n" + (sentence == null ? "" : sentence.trim().toLowerCase());
        return "tr_w2_" + fnvHex(norm); // v0.22 structured card format
    }
    /** Stable cache key for a whole-sentence translation. */
    public static String sentenceCacheKey(String sentence) {
        return "tr_s_" + fnvHex(sentence == null ? "" : sentence.trim().toLowerCase());
    }
    private static String fnvHex(String s) {
        long h = 0xcbf29ce484222325L;
        for (int i = 0; i < s.length(); i++) {
            h ^= s.charAt(i);
            h *= 0x100000001b3L;
        }
        return Long.toHexString(h);
    }
    public static String wordTranslateSystem() {
        return "你是英语老师，解释用户点的单词。严格按下面字段逐行输出，每行一个字段，"
            + "不要加标题、不要用 Markdown、不要多余解释；释义必须用中文，不要用英文解释：\n"
            + "英音：/音标/\n美音：/音标/\n词性：n.（只写词性缩写）\n"
            + "释义：核心中文释义（简短，多个义项用；分隔）\n"
            + "本句释义：结合句子语境用一句话说明这个词在这里的意思（中文）\n"
            + "常见搭配：搭配1（中文意思）；搭配2（中文意思）；搭配3（中文意思）\n"
            + "例句：一个简短英文例句\n例句翻译：例句的中文翻译";
    }
    /** Structured word-card fields parsed from the model reply (v0.22). */
    public static final class WordCard {
        public String phoneticUk = "", phoneticUs = "", pos = "";
        public String meaning = "", contextMeaning = "";
        public final List<String> collocations = new ArrayList<>();
        public String exampleEn = "", exampleZh = "";
        // v0.25 panorama fields (word detail page)
        public String roots = "", mnemonic = "", synonyms = "", antonyms = "";
        public String forms = "", imageKeyword = "";
        /** True when at least the core meaning was parsed (else render raw). */
        public boolean structured() { return !meaning.isEmpty(); }
    }
    /**
     * Parse the fielded word-card reply. Tolerates the old free-form format
     * (phonetics in /…/, "词性：v." inline, 释义：…本句释义：… run together)
     * so cached/odd replies still render structured when possible.
     */
    public static WordCard parseWordCard(String content) {
        WordCard w = new WordCard();
        if (content == null) return w;
        String text = content.replace("**", "").replace("\r", "");
        // Split on field labels (longest first in the alternation so
        // 本句释义/例句翻译 win over 释义/例句), tolerating run-together
        // old replies where fields share one line.
        java.util.regex.Matcher lm = Pattern.compile(
            "(本句释义|语境释义|核心释义|常见搭配|例句翻译|词根词缀|记忆法|同义词|反义词|词形变化|图片关键词|英音|美音|音标|词性|释义|搭配|例句)[:：]")
            .matcher(text);
        StringBuilder segmented = new StringBuilder();
        int lastEnd = 0;
        boolean anyLabel = false;
        while (lm.find()) {
            segmented.append(text, lastEnd, lm.start()).append('\n')
                .append(lm.group(1)).append('：');
            lastEnd = lm.end();
            anyLabel = true;
        }
        if (anyLabel) {
            segmented.append(text.substring(lastEnd));
            text = segmented.toString();
        }
        StringBuilder rest = new StringBuilder();
        for (String rawLine : text.split("\n")) {
            String line = rawLine.trim().replaceAll("^[#\\-*•>\\s]+", "");
            if (line.isEmpty()) continue;
            int colon = line.indexOf('：');
            String label = colon > 0 ? line.substring(0, colon).trim() : "";
            String value = colon > 0 ? line.substring(colon + 1).trim() : "";
            switch (label) {
                case "英音": w.phoneticUk = cleanPhonetic(value); break;
                case "美音": w.phoneticUs = cleanPhonetic(value); break;
                case "音标": {
                    List<String> ph = phoneticsIn(value);
                    if (!ph.isEmpty()) w.phoneticUk = ph.get(0);
                    if (ph.size() > 1) w.phoneticUs = ph.get(1);
                    break;
                }
                case "词性": w.pos = cleanPos(value); break;
                case "释义": case "核心释义":
                    if (w.meaning.isEmpty()) w.meaning = value; break;
                case "本句释义": case "语境释义":
                    if (w.contextMeaning.isEmpty()) w.contextMeaning = value; break;
                case "常见搭配": case "搭配":
                    for (String c : value.split("[；;]")) {
                        String t = c.trim();
                        if (!t.isEmpty()) w.collocations.add(t);
                    }
                    break;
                case "例句": if (w.exampleEn.isEmpty()) w.exampleEn = value; break;
                case "例句翻译": if (w.exampleZh.isEmpty()) w.exampleZh = value; break;
                case "词根词缀": if (w.roots.isEmpty()) w.roots = value; break;
                case "记忆法": if (w.mnemonic.isEmpty()) w.mnemonic = value; break;
                case "同义词": if (w.synonyms.isEmpty()) w.synonyms = value; break;
                case "反义词": if (w.antonyms.isEmpty()) w.antonyms = value; break;
                case "词形变化": if (w.forms.isEmpty()) w.forms = value; break;
                case "图片关键词": if (w.imageKeyword.isEmpty()) w.imageKeyword = value; break;
                default: rest.append(line).append('\n');
            }
        }
        String leftover = rest.toString().trim();
        if (w.phoneticUk.isEmpty() && w.phoneticUs.isEmpty()) {
            List<String> ph = phoneticsIn(leftover);
            if (!ph.isEmpty()) w.phoneticUk = ph.get(0);
            if (ph.size() > 1) w.phoneticUs = ph.get(1);
        }
        if (w.pos.isEmpty()) {
            Matcher m = Pattern.compile("\\b(n|v|vt|vi|adj|adv|prep|pron|conj|num|art|int)\\.")
                .matcher(leftover);
            if (m.find()) w.pos = m.group(1) + ".";
        }
        if (w.meaning.isEmpty() && !leftover.isEmpty()) {
            // old free-form reply: first leftover line that is mostly Chinese
            for (String line : leftover.split("\n")) {
                String t = line.trim();
                if (t.length() >= 2 && chineseRatio(t) > 0.3) { w.meaning = t; break; }
            }
        }
        return w;
    }
    private static String cleanPhonetic(String v) {
        List<String> ph = phoneticsIn(v);
        if (!ph.isEmpty()) return ph.get(0);
        return v == null ? "" : v.trim();
    }
    private static List<String> phoneticsIn(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        Matcher m = Pattern.compile("/[^/\\s][^/]*/").matcher(text);
        while (m.find() && out.size() < 2) out.add(m.group());
        return out;
    }
    private static String cleanPos(String v) {
        if (v == null) return "";
        Matcher m = Pattern.compile("(n|v|vt|vi|adj|adv|prep|pron|conj|num|art|int)\\.?")
            .matcher(v.trim().toLowerCase(java.util.Locale.US));
        return m.find() ? m.group(1) + "." : v.trim();
    }
    private static double chineseRatio(String t) {
        int zh = 0, total = 0;
        for (int i = 0; i < t.length(); i++) {
            char c = t.charAt(i);
            if (Character.isWhitespace(c)) continue;
            total++;
            if (c >= '\u4e00' && c <= '\u9fff') zh++;
        }
        return total == 0 ? 0 : (double) zh / total;
    }
    public static String wordTranslateUser(String word, String sentence) {
        return "单词：" + word + "\n句子：" + sentence;
    }
    public static String sentenceTranslateSystem() {
        return "你是英中字幕翻译。把用户给的英文句子翻译成自然的中文，只输出译文，"
            + "再另起一行用一句话点出句中一个值得注意的词组或结构（没有就不写）。";
    }

    // ---------- v0.3: categories ----------
    /** Distinct categories: 全部 first, then saved categories + item groups, 收藏 last. */
    public static List<String> groupsOf(List<Item> items, List<String> savedCategories) {
        List<String> out = new ArrayList<>();
        out.add("全部");
        if (savedCategories != null)
            for (String g : savedCategories)
                if (g != null && !g.trim().isEmpty() && !out.contains(g) && !"收藏".equals(g)) out.add(g);
        for (Item it : items) if (!out.contains(it.group)) out.add(it.group);
        out.add("收藏");
        return out;
    }

    /** Item count per category name (全部/收藏 included). */
    public static Map<String, Integer> categoryCounts(List<Item> items) {
        Map<String, Integer> out = new LinkedHashMap<>();
        int fav = 0;
        for (Item it : items) {
            Integer n = out.get(it.group);
            out.put(it.group, n == null ? 1 : n + 1);
            if (it.favorite) fav++;
        }
        out.put("全部", items.size());
        out.put("收藏", fav);
        return out;
    }

    // ---------- v0.42: category picker (one-screen, no long chip scroll) ----------
    /**
     * Recently-used categories, most recent first: chosen moves to front,
     * duplicates drop, 全部/收藏 never enter (they are pinned shortcuts),
     * capped at max.
     */
    public static List<String> recentCategoriesUpdate(List<String> recent,
            String chosen, int max) {
        List<String> out = new ArrayList<>();
        if (chosen != null && !chosen.trim().isEmpty()
                && !"全部".equals(chosen) && !"收藏".equals(chosen))
            out.add(chosen);
        if (recent != null) for (String g : recent) {
            if (g == null || g.trim().isEmpty() || out.contains(g)
                    || "全部".equals(g) || "收藏".equals(g)) continue;
            out.add(g);
        }
        int cap = max > 0 ? max : 8;
        while (out.size() > cap) out.remove(out.size() - 1);
        return out;
    }
    /**
     * Order for the category picker dialog. No query: 全部/收藏 pinned,
     * then recently used, then the rest by item count (name breaks ties).
     * With a query: only matches (every word must hit), prefix matches
     * first, then by count — so typing two letters lands on the category.
     */
    public static List<String> categoryPickerOrder(List<String> groups,
            Map<String, Integer> counts, List<String> recent, String query) {
        List<String> all = new ArrayList<>();
        if (groups != null) for (String g : groups)
            if (g != null && !g.trim().isEmpty() && !all.contains(g)) all.add(g);
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        java.util.function.ToIntFunction<String> cnt =
            g -> counts == null || counts.get(g) == null ? 0 : counts.get(g);
        if (!q.isEmpty()) {
            String[] words = q.split("\\s+");
            List<String> hits = new ArrayList<>();
            for (String g : all) {
                String hay = g.toLowerCase(java.util.Locale.ROOT);
                boolean ok = true;
                for (String w : words) if (!hay.contains(w)) { ok = false; break; }
                if (ok) hits.add(g);
            }
            hits.sort((a, b) -> {
                boolean pa = a.toLowerCase(java.util.Locale.ROOT).startsWith(q);
                boolean pb = b.toLowerCase(java.util.Locale.ROOT).startsWith(q);
                if (pa != pb) return pa ? -1 : 1;
                int c = Integer.compare(cnt.applyAsInt(b), cnt.applyAsInt(a));
                return c != 0 ? c : compareNaturalTitles(a, b);
            });
            return hits;
        }
        List<String> out = new ArrayList<>();
        if (all.contains("全部")) out.add("全部");
        if (all.contains("收藏")) out.add("收藏");
        if (recent != null) for (String g : recent)
            if (all.contains(g) && !out.contains(g)) out.add(g);
        List<String> rest = new ArrayList<>();
        for (String g : all) if (!out.contains(g)) rest.add(g);
        rest.sort((a, b) -> {
            int c = Integer.compare(cnt.applyAsInt(b), cnt.applyAsInt(a));
            return c != 0 ? c : compareNaturalTitles(a, b);
        });
        out.addAll(rest);
        return out;
    }
    /**
     * The few quick chips shown beside the 全部分类 button: 全部, the
     * current selection, recent ones, then biggest categories — capped
     * so the row never scrolls sideways again.
     */
    public static List<String> quickCategoryChips(List<String> groups,
            Map<String, Integer> counts, List<String> recent,
            String selected, int max) {
        List<String> ordered = categoryPickerOrder(groups, counts, recent, "");
        List<String> out = new ArrayList<>();
        int cap = max > 0 ? max : 3;
        if (ordered.contains("全部")) out.add("全部");
        if (selected != null && ordered.contains(selected) && !out.contains(selected))
            out.add(selected);
        for (String g : ordered) {
            if (out.size() >= cap) break;
            if (!out.contains(g) && !"收藏".equals(g)) out.add(g);
        }
        // 收藏 only as a quick chip when it is the current selection
        // (already added above); otherwise it lives in the picker.
        while (out.size() > cap) out.remove(out.size() - 1);
        return out;
    }

    /** Rename a category on all items; returns how many items moved. */
    public static int renameCategory(List<Item> items, String oldName, String newName) {
        int n = 0;
        for (Item it : items) if (it.group.equals(oldName)) { it.group = newName; n++; }
        return n;
    }

    /** Delete a category: its items fall back to the default category, nothing is removed. */
    public static int deleteCategory(List<Item> items, String name) {
        if (DEFAULT_GROUP.equals(name)) return 0;
        return renameCategory(items, name, DEFAULT_GROUP);
    }

    // ---------- v0.3: Baidu folder batch import ----------
    public static String dirOf(String path) {
        if (path == null) return "/";
        int i = path.lastIndexOf('/');
        return i <= 0 ? "/" : path.substring(0, i);
    }
    public static String baseName(String name) {
        if (name == null) return "";
        int i = name.lastIndexOf('.');
        return i > 0 ? name.substring(0, i) : name;
    }
    /** Last path segment, e.g. "/英语/字幕视频版" -> "字幕视频版"; "/" -> "百度网盘". */
    public static String folderNameOf(String path) {
        if (path == null || path.equals("/") || path.isEmpty()) return "百度网盘";
        String p = path.endsWith("/") ? path.substring(0, path.length() - 1) : path;
        int i = p.lastIndexOf('/');
        String name = i >= 0 ? p.substring(i + 1) : p;
        return name.isEmpty() ? "百度网盘" : name;
    }

    private static boolean looksZhName(String base) {
        String n = base.toLowerCase(java.util.Locale.US);
        return n.contains("中文") || n.contains("简体") || n.contains("繁体") || n.contains("双语")
            || n.matches(".*[._\\- ](zh|cn|chs|cht|chi|zho)([._\\- ].*)?$");
    }
    private static boolean looksEnName(String base) {
        String n = base.toLowerCase(java.util.Locale.US);
        return n.contains("英文") || n.contains("英语")
            || n.matches(".*[._\\- ](en|eng)([._\\- ].*)?$");
    }
    /** Subtitle base matches media base exactly or with a language suffix, e.g. lesson1.zh / lesson1_en. */
    private static boolean subtitleMatches(String mediaBase, String subBase) {
        if (subBase.equalsIgnoreCase(mediaBase)) return true;
        if (subBase.length() <= mediaBase.length()) return false;
        if (!subBase.regionMatches(true, 0, mediaBase, 0, mediaBase.length())) return false;
        char sep = subBase.charAt(mediaBase.length());
        return sep == '.' || sep == '_' || sep == '-' || sep == ' ';
    }

    /**
     * Pair same-directory subtitles to media files by name.
     * Returns media cloud path -> [english subtitle or null, chinese subtitle or null].
     */
    public static Map<String, BaiduFile[]> pairSubtitles(List<BaiduFile> media, List<BaiduFile> subs) {
        Map<String, BaiduFile[]> out = new LinkedHashMap<>();
        for (BaiduFile m : media) {
            BaiduFile[] pair = new BaiduFile[2];
            String mBase = baseName(m.name), mDir = dirOf(m.path);
            for (BaiduFile s : subs) {
                if (!dirOf(s.path).equals(mDir)) continue;
                String sBase = baseName(s.name);
                if (!subtitleMatches(mBase, sBase)) continue;
                if (looksZhName(sBase)) { if (pair[1] == null) pair[1] = s; }
                else if (looksEnName(sBase)) { if (pair[0] == null) pair[0] = s; }
                else if (pair[0] == null) pair[0] = s;
                else if (pair[1] == null) pair[1] = s;
            }
            if (pair[0] != null || pair[1] != null) out.put(m.path, pair);
        }
        return out;
    }

    public static final class ImportPlan {
        public final List<Item> newItems = new ArrayList<>();
        public int skipped = 0;      // already in library (dedup by cloud path)
        public int pairedSubs = 0;   // media files that got at least one subtitle paired
        public int updatedSubs = 0;  // existing items whose subtitle pairing was filled in
    }

    /**
     * Plan a batch import: register media as cloud items in the given category
     * without downloading. Existing items (same cloud path) are skipped, but a
     * missing subtitle pairing on them is filled in. Does not mutate newItems
     * into the library; caller adds plan.newItems and persists.
     */
    public static ImportPlan planImport(List<Item> existing, List<BaiduFile> media,
                                        List<BaiduFile> subs, String category, long nowMs) {
        ImportPlan plan = new ImportPlan();
        String cat = category == null || category.trim().isEmpty() ? DEFAULT_GROUP : category.trim();
        Map<String, BaiduFile[]> pairs = pairSubtitles(media, subs);
        Map<String, Item> byCloud = new LinkedHashMap<>();
        for (Item it : existing) if (it.isCloud()) byCloud.put(it.cloudPath, it);
        java.util.Set<String> seen = new java.util.HashSet<>();
        for (BaiduFile m : media) {
            if (!seen.add(m.path)) { plan.skipped++; continue; }
            BaiduFile[] pair = pairs.get(m.path);
            Item old = byCloud.get(m.path);
            if (old != null) {
                plan.skipped++;
                boolean changed = false;
                if (pair != null && pair[0] != null && old.subEnPath.isEmpty()) {
                    old.subEnPath = pair[0].path; old.subEnFsId = pair[0].fsId; changed = true;
                }
                if (pair != null && pair[1] != null && old.subZhPath.isEmpty()) {
                    old.subZhPath = pair[1].path; old.subZhFsId = pair[1].fsId; changed = true;
                }
                if (old.cloudFsId == 0 && m.fsId != 0) { old.cloudFsId = m.fsId; changed = true; }
                if (changed) plan.updatedSubs++;
                continue;
            }
            Item it = new Item();
            it.id = m.fsId != 0 ? "bd" + m.fsId : "bd" + Integer.toHexString(m.path.hashCode());
            it.title = baseName(m.name);
            it.path = "";
            it.source = "百度网盘";
            it.group = cat;
            it.size = m.size;
            it.dateMs = m.mtime > 0 ? m.mtime * 1000L : nowMs;
            it.downloaded = false;
            it.cloudPath = m.path;
            it.cloudFsId = m.fsId;
            if (pair != null) {
                plan.pairedSubs++;
                if (pair[0] != null) { it.subEnPath = pair[0].path; it.subEnFsId = pair[0].fsId; }
                if (pair[1] != null) { it.subZhPath = pair[1].path; it.subZhFsId = pair[1].fsId; }
            }
            plan.newItems.add(it);
        }
        return plan;
    }

    // ---------- v0.7: home / channels / learn stats + cue gestures ----------
    /** Word-translation trigger: long-press (default, avoids mis-taps) or single tap (legacy). */
    public static final int WORD_TAP_LONG_PRESS = 0;
    public static final int WORD_TAP_CLICK = 1;
    public static final int GESTURE_TAP = 0, GESTURE_LONG_PRESS = 1, GESTURE_DOUBLE_TAP = 2;
    /**
     * What a gesture on a subtitle line should do: "play" (jump to the cue),
     * "word" (word translation card) or "sentence" (whole-sentence card).
     * English line: in long-press mode a plain tap ALWAYS plays, even on a
     * word; long-press / double-tap on a word opens its translation.
     * Chinese line: tap plays; long-press shows the sentence card.
     */
    public static String cueGestureAction(boolean englishLine, int wordTapMode, int gesture) {
        if (!englishLine) return gesture == GESTURE_TAP ? "play" : "sentence";
        if (gesture == GESTURE_LONG_PRESS || gesture == GESTURE_DOUBLE_TAP) return "word";
        return wordTapMode == WORD_TAP_CLICK ? "word" : "play";
    }

    /**
     * v0.38: geometric hit test for the inline 解析/✎ suffix.
     * Rects are glyph bounds [left, top, right, bottom] per line segment
     * (a range may wrap). Only a point inside a glyph rect (plus a tiny
     * tolerance) counts: 1 = 解析, 2 = ✎, 0 = neither (blank area,
     * e.g. right of the line end, must fall through to tap-to-play).
     * The old offset-based test clamped any tap past the line end to
     * the last character (✎), so the whole blank area opened the fix
     * menu.
     */
    public static int cueActionHit(float x, float y,
            float[][] analyzeRects, float[][] editRects, float tol) {
        if (pointInRects(x, y, analyzeRects, tol)) return 1;
        if (pointInRects(x, y, editRects, tol)) return 2;
        return 0;
    }
    public static boolean pointInRects(float x, float y, float[][] rects, float tol) {
        if (rects == null) return false;
        for (float[] r : rects) {
            if (r == null || r.length < 4) continue;
            if (x >= r[0] - tol && x <= r[2] + tol
                && y >= r[1] - tol && y <= r[3] + tol) return true;
        }
        return false;
    }

    /** Case-insensitive title/category/source search; blank query returns all. */
    public static List<Item> searchItems(List<Item> items, String query) {
        return searchItems(items, query, 0);
    }

    // ---------- v0.10: fast retrieval inside a huge category ----------
    /** Split a query into lowercase keywords (whitespace, incl. full-width). */
    public static List<String> searchTokens(String query) {
        List<String> out = new ArrayList<>();
        if (query == null) return out;
        for (String t : query.toLowerCase(java.util.Locale.US).split("[\\s\\u3000]+"))
            if (!t.isEmpty()) out.add(t);
        return out;
    }

    /**
     * The lesson/episode number in a title (v0.27 scoring, was simply
     * the longest digit run): "englishpod_0169dg" -> 169,
     * "englishpod_B0001pr" -> 1, "001. Elementary - ..." -> 1,
     * "1 - Dialogue" -> 1, and a series number glued to the series
     * name ("englishpod365_0014dg") loses to the real lesson number.
     * Digit runs are scored: followed by a known part suffix
     * (dg/pb/rv/pr) strongest, then leading position, separator or
     * single-letter prefix (B0003), then run length; a run glued to a
     * long letter prefix with another run later is penalised as a
     * series number. Ties keep the earliest run. -1 if none.
     */
    public static long itemNumber(String title) {
        if (title == null) return -1;
        String t = title.trim();
        // strip a media extension so its digits (none normally) and the
        // suffix logic see the bare name
        int dot = t.lastIndexOf('.');
        if (dot > 0) {
            String ext = t.substring(dot + 1).toLowerCase(java.util.Locale.US);
            if (ext.matches("mp3|m4a|aac|wav|flac|ogg|mp4|mov|mkv|avi|webm"))
                t = t.substring(0, dot);
        }
        long best = -1;
        int bestScore = Integer.MIN_VALUE, i = 0, n = t.length();
        // count digit runs first (series-number penalty needs to know
        // whether another run follows)
        int runs = 0;
        for (int k = 0; k < n; k++)
            if (Character.isDigit(t.charAt(k))
                    && (k == 0 || !Character.isDigit(t.charAt(k - 1)))) runs++;
        int runIndex = 0;
        while (i < n) {
            if (!Character.isDigit(t.charAt(i))) { i++; continue; }
            int j = i;
            while (j < n && Character.isDigit(t.charAt(j))) j++;
            runIndex++;
            int score = Math.min(j - i, 4) * 5;
            // letters right after the run: known part suffix?
            int k = j;
            while (k < n && Character.isLetter(t.charAt(k))) k++;
            String after = t.substring(j, k).toLowerCase(java.util.Locale.US);
            if (after.equals("dg") || after.equals("pb")
                    || after.equals("rv") || after.equals("pr")) score += 100;
            if (i == 0) score += 60; // leading "001. ..." / "1 - ..."
            else {
                char prev = t.charAt(i - 1);
                if (prev == '_' || prev == '-' || prev == ' ' || prev == '.'
                        || prev == (char) 0x3000) score += 50;
                else if (Character.isLetter(prev)) {
                    // letter prefix: "B0003" (single letter after a
                    // separator) is a lesson prefix; a long glued
                    // prefix ("englishpod365") is a series number when
                    // a real lesson number follows later.
                    int p = i - 1;
                    while (p >= 0 && Character.isLetter(t.charAt(p))) p--;
                    int letters = i - 1 - p;
                    if (letters == 1) score += 40;
                    else if (runIndex < runs) score -= 80;
                }
            }
            if (score > bestScore) {
                try {
                    best = Long.parseLong(t.substring(i, j));
                    bestScore = score;
                } catch (NumberFormatException e) { /* keep previous */ }
            }
            i = j;
        }
        return best;
    }

    private static boolean isAllDigits(String t) {
        if (t.isEmpty()) return false;
        for (int i = 0; i < t.length(); i++) if (!Character.isDigit(t.charAt(i))) return false;
        return true;
    }

    /**
     * Multi-keyword AND search over title/category/source, ranked for big
     * categories: exact episode-number matches first (query "170" puts
     * 0170dg/pb/rv ahead of 1170 or 1700), then title-only matches, then
     * matches that needed the category/source text. Ties follow sortMode
     * (see SORT_* constants). Blank query returns all in
     * the original order.
     */
    public static List<Item> searchItems(List<Item> items, String query, int sortMode) {
        List<String> tokens = searchTokens(query);
        List<Item> out = new ArrayList<>();
        if (items == null) return out;
        if (tokens.isEmpty()) { out.addAll(items); return out; }
        final Map<Item, Integer> rank = new java.util.IdentityHashMap<>();
        for (Item it : items) {
            String title = it.title.toLowerCase(java.util.Locale.US);
            String hay = title + " " + it.group.toLowerCase(java.util.Locale.US)
                + " " + it.source.toLowerCase(java.util.Locale.US);
            boolean allInTitle = true, matched = true, exactNumber = false;
            long num = itemNumber(it.title);
            for (String t : tokens) {
                if (!hay.contains(t)) { matched = false; break; }
                if (!title.contains(t)) allInTitle = false;
                if (isAllDigits(t)) {
                    try { if (Long.parseLong(t) == num) exactNumber = true; }
                    catch (NumberFormatException ignored) {}
                }
            }
            if (!matched) continue;
            rank.put(it, exactNumber ? 0 : allInTitle ? 1 : 2);
            out.add(it);
        }
        out.sort((a, b) -> {
            int ra = rank.get(a), rb = rank.get(b);
            if (ra != rb) return Integer.compare(ra, rb);
            return compareBySortMode(a, b, sortMode);
        });
        return out;
    }

    // status quick-filters for the playlist (v0.32: only these five chips;
    // the old 有字幕 chip and dg·365-style suffix chips were removed)
    public static final int FILTER_ALL = 0, FILTER_UNPLAYED = 1, FILTER_PLAYED = 2,
        FILTER_FAVORITE = 3, FILTER_DOWNLOADED = 4, FILTER_HAS_SUB = 5;
    public static final int[] STATUS_FILTERS = {
        FILTER_ALL, FILTER_UNPLAYED, FILTER_PLAYED, FILTER_FAVORITE, FILTER_DOWNLOADED};
    public static final String[] STATUS_FILTER_NAMES = {
        "全部状态", "未听", "已听", "收藏", "已下载"};

    /**
     * v0.32: a filter value that no longer has a chip (old 有字幕, or any
     * out-of-range value) falls back to 全部状态, so an upgrade can never
     * leave the playlist silently filtered by a removed chip.
     */
    public static int normalizeStatusFilter(int filter) {
        for (int f : STATUS_FILTERS) if (f == filter) return filter;
        return FILTER_ALL;
    }

    /**
     * Keep only items in the given state. subtitleIds carries ids that have
     * a saved subtitle file on disk (AI/imported); paired cloud subtitles
     * (subEnPath/subZhPath) always count as having subtitles. The
     * FILTER_HAS_SUB case is kept for logic compatibility but is no
     * longer reachable from the UI (normalizeStatusFilter maps it away).
     */
    public static List<Item> filterByStatus(List<Item> items, int filter,
                                            java.util.Set<String> subtitleIds) {
        List<Item> out = new ArrayList<>();
        if (items == null) return out;
        for (Item it : items) {
            boolean keep;
            switch (filter) {
                case FILTER_UNPLAYED: keep = it.playCount <= 0; break;
                case FILTER_PLAYED: keep = it.playCount > 0; break;
                case FILTER_FAVORITE: keep = it.favorite; break;
                case FILTER_DOWNLOADED: keep = it.downloaded; break;
                case FILTER_HAS_SUB:
                    keep = (it.subEnPath != null && !it.subEnPath.isEmpty())
                        || (it.subZhPath != null && !it.subZhPath.isEmpty())
                        || (subtitleIds != null && subtitleIds.contains(it.id));
                    break;
                default: keep = true;
            }
            if (keep) out.add(it);
        }
        return out;
    }

    /**
     * Trailing letter suffix after the episode number, lowercased
     * ("englishpod_0169dg" -> "dg"); "" when the title has no such suffix.
     * A media extension is stripped first.
     */
    public static String titleSuffix(String title) {
        if (title == null) return "";
        String t = title.trim().toLowerCase(java.util.Locale.US);
        int dot = t.lastIndexOf('.');
        if (dot > 0 && t.length() - dot <= 5) t = t.substring(0, dot);
        int i = t.length();
        while (i > 0 && t.charAt(i - 1) >= 'a' && t.charAt(i - 1) <= 'z') i--;
        if (i == t.length() || i == 0) return "";
        if (!Character.isDigit(t.charAt(i - 1))) return "";
        return t.substring(i);
    }

    /** Most common title suffixes (count >= minCount), busiest first. */
    public static List<String> commonSuffixes(List<Item> items, int minCount, int max) {
        Map<String, Integer> counts = new java.util.HashMap<>();
        if (items != null) for (Item it : items) {
            String s = titleSuffix(it.title);
            if (s.length() >= 1 && s.length() <= 4)
                counts.put(s, counts.containsKey(s) ? counts.get(s) + 1 : 1);
        }
        List<String> out = new ArrayList<>();
        for (Map.Entry<String, Integer> e : counts.entrySet())
            if (e.getValue() >= Math.max(1, minCount)) out.add(e.getKey());
        out.sort((a, b) -> {
            int c = Integer.compare(counts.get(b), counts.get(a));
            return c != 0 ? c : a.compareTo(b);
        });
        if (max > 0 && out.size() > max) return new ArrayList<>(out.subList(0, max));
        return out;
    }

    /** Keep only items whose title suffix equals the given one ("" = all). */
    public static List<Item> filterBySuffix(List<Item> items, String suffix) {
        List<Item> out = new ArrayList<>();
        if (items == null) return out;
        if (suffix == null || suffix.isEmpty()) { out.addAll(items); return out; }
        for (Item it : items) if (suffix.equals(titleSuffix(it.title))) out.add(it);
        return out;
    }

    public static final class CategoryStat {
        public String name = "";
        public int count = 0, playedCount = 0, totalPlays = 0;
        public long latestMs = 0;
    }
    /** Per-category card stats (incl. saved empty categories), saved order first. */
    public static List<CategoryStat> categoryStats(List<Item> items, List<String> savedCategories) {
        Map<String, CategoryStat> map = new LinkedHashMap<>();
        if (savedCategories != null) for (String g : savedCategories) {
            if (g == null || g.trim().isEmpty() || "全部".equals(g) || "收藏".equals(g)) continue;
            if (!map.containsKey(g)) { CategoryStat st = new CategoryStat(); st.name = g; map.put(g, st); }
        }
        for (Item it : items) {
            CategoryStat st = map.get(it.group);
            if (st == null) { st = new CategoryStat(); st.name = it.group; map.put(it.group, st); }
            st.count++;
            if (it.playCount > 0) st.playedCount++;
            st.totalPlays += it.playCount;
            if (it.dateMs > st.latestMs) st.latestMs = it.dateMs;
        }
        return new ArrayList<>(map.values());
    }

    public static final class LibraryStat {
        public int total = 0, playedItems = 0, favorites = 0, downloaded = 0, cloud = 0, totalPlays = 0;
    }
    public static LibraryStat libraryStats(List<Item> items) {
        LibraryStat st = new LibraryStat();
        for (Item it : items) {
            st.total++;
            if (it.playCount > 0) st.playedItems++;
            if (it.favorite) st.favorites++;
            if (it.downloaded) st.downloaded++;
            if (it.isCloud()) st.cloud++;
            st.totalPlays += it.playCount;
        }
        return st;
    }

    /** Recently played first: the last-opened item, then most-played / newest. */
    public static List<Item> recentItems(List<Item> items, String lastItemId, int limit) {
        List<Item> out = new ArrayList<>();
        for (Item it : items) if (it.id.equals(lastItemId)) out.add(it);
        List<Item> rest = new ArrayList<>();
        for (Item it : items) if (!out.contains(it) && it.playCount > 0) rest.add(it);
        rest.sort((a, b) -> a.playCount != b.playCount
            ? Integer.compare(b.playCount, a.playCount) : Long.compare(b.dateMs, a.dateMs));
        out.addAll(rest);
        if (limit > 0 && out.size() > limit) return new ArrayList<>(out.subList(0, limit));
        return out;
    }

    /** Stable cover colour slot for a category/item name (same name, same colour). */
    public static int coverColorIndex(String name, int paletteSize) {
        if (paletteSize <= 0) return 0;
        int h = name == null ? 0 : name.hashCode();
        return ((h % paletteSize) + paletteSize) % paletteSize;
    }
    /** Playback progress 0-100 for the continue-playing card; 0 when unknown. */
    public static int progressPercent(Item it) {
        if (it == null || it.durationMs <= 0 || it.lastPosMs <= 0) return 0;
        long pct = it.lastPosMs * 100 / it.durationMs;
        return (int) Math.max(0, Math.min(100, pct));
    }

    // ---------- v0.9: single / batch deletion of imported materials ----------
    /** Toggle one id in a selection set; returns true when now selected. */
    public static boolean toggleSelection(java.util.Set<String> selected, String id) {
        if (selected == null || id == null || id.isEmpty()) return false;
        if (selected.contains(id)) { selected.remove(id); return false; }
        selected.add(id);
        return true;
    }
    /** Select every visible item (current category/search scope); returns scope size. */
    public static int selectAllVisible(java.util.Set<String> selected, List<Item> visible) {
        int n = 0;
        if (selected == null || visible == null) return 0;
        for (Item it : visible) {
            if (it == null || it.id == null || it.id.isEmpty() || "sample".equals(it.id)) continue;
            selected.add(it.id); n++;
        }
        return n;
    }
    /** True when every selectable visible item is already selected (and scope non-empty). */
    public static boolean allVisibleSelected(java.util.Set<String> selected, List<Item> visible) {
        if (selected == null || visible == null) return false;
        int selectable = 0;
        for (Item it : visible) {
            if (it == null || "sample".equals(it.id)) continue;
            selectable++;
            if (!selected.contains(it.id)) return false;
        }
        return selectable > 0;
    }
    /** Drop selected ids that are no longer in the visible scope (filter changed). */
    public static void pruneSelection(java.util.Set<String> selected, List<Item> visible) {
        if (selected == null) return;
        java.util.Set<String> keep = new java.util.HashSet<>();
        if (visible != null) for (Item it : visible) if (it != null) keep.add(it.id);
        selected.retainAll(keep);
    }

    public static final class DeletePlan {
        public int count = 0;          // entries to remove from the library
        public int cloudCount = 0;     // Baidu entries (cloud originals untouched)
        public int downloadedCount = 0;// entries with an app-local file copy
        public int favoriteCount = 0;
        public long localBytes = 0;    // app-private media + subtitle bytes (caller-measured)
        public boolean includesCurrent = false;
        public List<Item> targets = new ArrayList<>();
    }
    /**
     * Summarise a deletion before confirming. localBytesById carries the real
     * on-disk size of each item's app-private copy + subtitles (0/absent for
     * cloud-only entries); the built-in sample is never deletable.
     */
    public static DeletePlan planDeletion(List<Item> items, java.util.Set<String> ids,
                                          Map<String, Long> localBytesById, String currentId) {
        DeletePlan plan = new DeletePlan();
        if (items == null || ids == null) return plan;
        for (Item it : items) {
            if (it == null || !ids.contains(it.id) || "sample".equals(it.id)) continue;
            plan.targets.add(it);
            plan.count++;
            if (it.isCloud()) plan.cloudCount++;
            if (it.downloaded && it.path != null && !it.path.isEmpty()) plan.downloadedCount++;
            if (it.favorite) plan.favoriteCount++;
            if (localBytesById != null) {
                Long b = localBytesById.get(it.id);
                if (b != null && b > 0) plan.localBytes += b;
            }
            if (currentId != null && currentId.equals(it.id)) plan.includesCurrent = true;
        }
        return plan;
    }
    /** Remove the given ids from the library in place; returns removed items. */
    public static List<Item> removeItems(List<Item> items, java.util.Set<String> ids) {
        List<Item> removed = new ArrayList<>();
        if (items == null || ids == null) return removed;
        java.util.Iterator<Item> iter = items.iterator();
        while (iter.hasNext()) {
            Item it = iter.next();
            if (it != null && ids.contains(it.id) && !"sample".equals(it.id)) {
                removed.add(it);
                iter.remove();
            }
        }
        return removed;
    }
    // ---------- v0.32: clear downloads / clear subtitles (entries kept) ----------
    /**
     * Only a cloud entry with an app-local copy can have its download
     * cleared: the entry stays and streams from Baidu again. A local-only
     * import has no cloud original to fall back to, so it is never
     * eligible (deleting its file would strand the entry).
     */
    public static boolean canClearDownload(Item it) {
        return it != null && !"sample".equals(it.id) && (it.isCloud() || it.isStream())
            && it.downloaded && it.path != null && !it.path.isEmpty();
    }

    public static final class ClearPlan {
        public int count = 0;           // entries that will actually be cleared
        public int skippedCount = 0;    // selected but not eligible / nothing to clear
        public long bytes = 0;          // caller-measured bytes to release
        public boolean includesCurrent = false;
        public List<Item> targets = new ArrayList<>();
    }

    /**
     * Summarise a clear-downloads action before confirming. bytesById
     * carries each item's real app-local media size; ineligible selections
     * (not downloaded, local-only, sample) are counted as skipped so the
     * dialog can say exactly what will and will not happen.
     */
    public static ClearPlan planClearDownloads(List<Item> items, java.util.Set<String> ids,
                                               Map<String, Long> bytesById, String currentId) {
        ClearPlan plan = new ClearPlan();
        if (items == null || ids == null) return plan;
        for (Item it : items) {
            if (it == null || !ids.contains(it.id)) continue;
            if (!canClearDownload(it)) { plan.skippedCount++; continue; }
            plan.targets.add(it);
            plan.count++;
            if (bytesById != null) {
                Long b = bytesById.get(it.id);
                if (b != null && b > 0) plan.bytes += b;
            }
            if (currentId != null && currentId.equals(it.id)) plan.includesCurrent = true;
        }
        return plan;
    }

    /**
     * Summarise a clear-subtitles action. hasSubtitleIds carries ids with
     * a saved subtitle file on disk; entries without one are skipped.
     * Clearing only removes the app-saved English+Chinese subtitle copy:
     * the entry, its download and play record all stay.
     */
    public static ClearPlan planClearSubtitles(List<Item> items, java.util.Set<String> ids,
                                               java.util.Set<String> hasSubtitleIds,
                                               Map<String, Long> bytesById, String currentId) {
        ClearPlan plan = new ClearPlan();
        if (items == null || ids == null) return plan;
        for (Item it : items) {
            if (it == null || !ids.contains(it.id)) continue;
            if ("sample".equals(it.id) || hasSubtitleIds == null
                    || !hasSubtitleIds.contains(it.id)) { plan.skippedCount++; continue; }
            plan.targets.add(it);
            plan.count++;
            if (bytesById != null) {
                Long b = bytesById.get(it.id);
                if (b != null && b > 0) plan.bytes += b;
            }
            if (currentId != null && currentId.equals(it.id)) plan.includesCurrent = true;
        }
        return plan;
    }

    /**
     * Safety guard for file deletion: only files inside the app-private
     * directory may be deleted. Local imports are copied there, so the
     * user's original file elsewhere on the phone is never touched.
     */
    public static boolean isAppPrivatePath(String path, String filesDir) {
        if (path == null || filesDir == null || path.isEmpty() || filesDir.isEmpty()) return false;
        String base = filesDir.endsWith("/") ? filesDir : filesDir + "/";
        return path.startsWith(base) && !path.contains("/../");
    }

    // ---------- v0.11: Markdown parsing for AI replies (解析/翻译卡) ----------
    // Pure-logic block + inline parser (no Android deps) so the renderer in
    // MainActivity stays thin and malformed model output degrades to
    // readable plain text instead of crashing or showing raw symbols.
    public static final int MD_HEADING = 1, MD_PARA = 2, MD_QUOTE = 3,
        MD_HR = 4, MD_UL = 5, MD_OL = 6, MD_TABLE = 7, MD_CODE = 8;

    public static final class MdBlock {
        public int type; public int level = 0;      // heading level / list indent
        public String text = "";                    // inline-markdown source
        public String marker = "";                  // ordered-list number label
        public List<List<String>> rows;             // table cells (row 0 = header)
        public MdBlock(int type, String text) { this.type = type; this.text = text == null ? "" : text; }
    }

    /** One inline run: plain/bold/italic/code/link segment of a line. */
    public static final class MdRun {
        public String text = "";
        public boolean bold = false, italic = false, code = false, strike = false;
        public String link = "";                    // non-empty for [text](url)
        public MdRun(String t) { text = t == null ? "" : t; }
    }

    private static final Pattern MD_HEADING_RE =
        Pattern.compile("^\\s{0,3}(#{1,6})\\s+(.*?)\\s*#*\\s*$");
    private static final Pattern MD_HR_RE =
        Pattern.compile("^\\s{0,3}([-*_])(\\s*\\1){2,}\\s*$");
    private static final Pattern MD_UL_RE =
        Pattern.compile("^(\\s*)[-*+•]\\s+(.*)$");
    private static final Pattern MD_OL_RE =
        Pattern.compile("^(\\s*)(\\d{1,3})[.、)]\\s+(.*)$");
    private static final Pattern MD_TABLE_SEP_RE =
        Pattern.compile("^\\s*\\|?[\\s:|-]+\\|?\\s*$");

    private static boolean isTableRow(String line) {
        String t = line.trim();
        return t.contains("|") && t.replace("|", "").trim().length() > 0
            && (t.startsWith("|") || t.endsWith("|") || t.split("\\|", -1).length >= 3);
    }
    private static boolean isTableSep(String line) {
        String t = line.trim();
        return t.contains("-") && t.contains("|") && MD_TABLE_SEP_RE.matcher(t).matches();
    }
    private static List<String> tableCells(String line) {
        String t = line.trim();
        if (t.startsWith("|")) t = t.substring(1);
        if (t.endsWith("|") && !t.endsWith("\\|")) t = t.substring(0, t.length() - 1);
        List<String> out = new ArrayList<>();
        for (String c : t.split("\\|", -1)) out.add(c.trim().replace("\\|", "|"));
        return out;
    }
    /** Join wrapped lines: space only between two ASCII word characters. */
    private static String joinLines(String a, String b) {
        if (a.isEmpty()) return b;
        if (b.isEmpty()) return a;
        char x = a.charAt(a.length() - 1), y = b.charAt(0);
        boolean needSpace = x < 128 && y < 128
            && Character.isLetterOrDigit(x) && Character.isLetterOrDigit(y);
        return a + (needSpace ? " " : "") + b;
    }

    /**
     * Parse Markdown into blocks. Tolerant by design: unclosed fences,
     * tables without a separator row, stray symbols etc. still produce
     * readable blocks; nothing is dropped except blank lines and the
     * table separator row itself.
     */
    public static List<MdBlock> parseMarkdown(String md) {
        List<MdBlock> out = new ArrayList<>();
        if (md == null) return out;
        String[] lines = md.replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
        int i = 0;
        while (i < lines.length) {
            String line = lines[i];
            String t = line.trim();
            if (t.isEmpty()) { i++; continue; }
            // fenced code block (unclosed fence: take the rest)
            if (t.startsWith("```") || t.startsWith("~~~")) {
                String fence = t.substring(0, 3);
                StringBuilder sb = new StringBuilder();
                i++;
                while (i < lines.length && !lines[i].trim().startsWith(fence)) {
                    if (sb.length() > 0) sb.append('\n');
                    sb.append(lines[i]); i++;
                }
                if (i < lines.length) i++; // closing fence
                out.add(new MdBlock(MD_CODE, sb.toString()));
                continue;
            }
            Matcher hm = MD_HEADING_RE.matcher(line);
            if (hm.matches()) {
                MdBlock b = new MdBlock(MD_HEADING, hm.group(2).trim());
                b.level = hm.group(1).length();
                out.add(b); i++; continue;
            }
            if (MD_HR_RE.matcher(line).matches()) {
                out.add(new MdBlock(MD_HR, "")); i++; continue;
            }
            // table: header row + separator, or >=2 consecutive pipe rows
            // (models sometimes omit the separator; still render as table)
            if (isTableRow(line) && i + 1 < lines.length
                    && (isTableSep(lines[i + 1]) || isTableRow(lines[i + 1]))) {
                MdBlock b = new MdBlock(MD_TABLE, "");
                b.rows = new ArrayList<>();
                b.rows.add(tableCells(line)); i++;
                if (i < lines.length && isTableSep(lines[i])) i++;
                int cols = b.rows.get(0).size();
                while (i < lines.length && isTableRow(lines[i]) && !isTableSep(lines[i])) {
                    List<String> cells = tableCells(lines[i]);
                    while (cells.size() < cols) cells.add("");
                    if (cells.size() > cols) { // fold overflow into last cell
                        StringBuilder last = new StringBuilder(cells.get(cols - 1));
                        for (int k = cols; k < cells.size(); k++)
                            last.append(" | ").append(cells.get(k));
                        cells = new ArrayList<>(cells.subList(0, cols));
                        cells.set(cols - 1, last.toString());
                    }
                    b.rows.add(cells); i++;
                }
                out.add(b); continue;
            }
            // blockquote: merge consecutive > lines (blank > keeps paragraph)
            if (t.startsWith(">")) {
                StringBuilder sb = new StringBuilder();
                while (i < lines.length && lines[i].trim().startsWith(">")) {
                    String q = lines[i].trim().substring(1).trim();
                    if (q.isEmpty()) { if (sb.length() > 0) sb.append('\n'); }
                    else sb.append(joinLines(sb.toString(), q).substring(sb.length()));
                    i++;
                }
                String text = sb.toString().trim();
                if (!text.isEmpty()) out.add(new MdBlock(MD_QUOTE, text));
                continue;
            }
            Matcher um = MD_UL_RE.matcher(line);
            if (um.matches()) {
                MdBlock b = new MdBlock(MD_UL, um.group(2).trim());
                b.level = Math.min(3, um.group(1).length() / 2);
                out.add(b); i++; continue;
            }
            Matcher om = MD_OL_RE.matcher(line);
            if (om.matches()) {
                MdBlock b = new MdBlock(MD_OL, om.group(3).trim());
                b.level = Math.min(3, om.group(1).length() / 2);
                b.marker = om.group(2);
                out.add(b); i++; continue;
            }
            // paragraph: merge following plain lines until a block starter
            StringBuilder sb = new StringBuilder(t);
            i++;
            while (i < lines.length) {
                String n = lines[i], nt = n.trim();
                if (nt.isEmpty() || nt.startsWith(">") || nt.startsWith("```")
                        || MD_HEADING_RE.matcher(n).matches() || MD_HR_RE.matcher(n).matches()
                        || MD_UL_RE.matcher(n).matches() || MD_OL_RE.matcher(n).matches()
                        || (isTableRow(n) && i + 1 < lines.length
                            && (isTableSep(lines[i + 1]) || isTableRow(lines[i + 1]))))
                    break;
                sb.append(joinLines(sb.toString(), nt).substring(sb.length()));
                i++;
            }
            out.add(new MdBlock(MD_PARA, sb.toString()));
        }
        return out;
    }

    /**
     * Parse inline Markdown (**bold**, *italic*, `code`, [text](url),
     * ~~strike~~) into styled runs. Unclosed markers stay as literal
     * text so content is never lost. Underscore emphasis only counts at
     * word boundaries, so snake_case identifiers are left alone.
     */
    public static List<MdRun> parseInline(String s) {
        List<MdRun> out = new ArrayList<>();
        if (s == null || s.isEmpty()) return out;
        StringBuilder plain = new StringBuilder();
        int i = 0, n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            // escape
            if (c == '\\' && i + 1 < n && "*_`~[]()#>|\\".indexOf(s.charAt(i + 1)) >= 0) {
                plain.append(s.charAt(i + 1)); i += 2; continue;
            }
            // inline code
            if (c == '`') {
                int ticks = 1;
                while (i + ticks < n && s.charAt(i + ticks) == '`') ticks++;
                String fence = s.substring(i, i + ticks);
                int end = s.indexOf(fence, i + ticks);
                if (end > i + ticks) {
                    flushPlain(out, plain);
                    MdRun r = new MdRun(s.substring(i + ticks, end).trim());
                    r.code = true; out.add(r);
                    i = end + ticks; continue;
                }
                plain.append(fence); i += ticks; continue;
            }
            // link [text](url) / image ![alt](url) -> show alt/text
            if (c == '[' || (c == '!' && i + 1 < n && s.charAt(i + 1) == '[')) {
                int start = c == '!' ? i + 1 : i;
                int close = s.indexOf("](", start);
                int endParen = close < 0 ? -1 : s.indexOf(')', close + 2);
                if (close > start && endParen > close) {
                    flushPlain(out, plain);
                    MdRun r = new MdRun(s.substring(start + 1, close));
                    r.link = s.substring(close + 2, endParen).trim();
                    out.add(r);
                    i = endParen + 1; continue;
                }
                plain.append(c); i++; continue;
            }
            // bold / italic / strike with ** __ * _ ~~
            String marker = null;
            if ((c == '*' || c == '_') && i + 2 < n
                    && s.charAt(i + 1) == c && s.charAt(i + 2) == c) marker = "" + c + c + c;
            else if ((c == '*' || c == '_') && i + 1 < n && s.charAt(i + 1) == c) marker = "" + c + c;
            else if (c == '~' && i + 1 < n && s.charAt(i + 1) == '~') marker = "~~";
            else if (c == '*' || c == '_') marker = "" + c;
            if (marker != null) {
                boolean underscore = c == '_';
                boolean boundaryOk = !underscore || i == 0
                    || !Character.isLetterOrDigit(s.charAt(i - 1));
                int contentStart = i + marker.length();
                int end = boundaryOk ? findMarkerEnd(s, marker, contentStart) : -1;
                if (end > contentStart) {
                    String inner = s.substring(contentStart, end);
                    if (!inner.trim().isEmpty()
                            && (!underscore || end + marker.length() >= n
                                || !Character.isLetterOrDigit(s.charAt(end + marker.length())))) {
                        flushPlain(out, plain);
                        for (MdRun r : parseInline(inner)) {
                            if (marker.length() >= 2 && !marker.equals("~~")) r.bold = true;
                            if (marker.length() == 1 || marker.length() == 3) r.italic = true;
                            if (marker.equals("~~")) r.strike = true;
                            out.add(r);
                        }
                        i = end + marker.length(); continue;
                    }
                }
                plain.append(marker); i += marker.length(); continue;
            }
            plain.append(c); i++;
        }
        flushPlain(out, plain);
        return out;
    }
    private static void flushPlain(List<MdRun> out, StringBuilder plain) {
        if (plain.length() > 0) { out.add(new MdRun(plain.toString())); plain.setLength(0); }
    }
    /** Find a closing emphasis marker, skipping escaped/code spans. */
    private static int findMarkerEnd(String s, String marker, int from) {
        int idx = from;
        while (idx < s.length()) {
            int hit = s.indexOf(marker, idx);
            if (hit < 0) return -1;
            // single * must not match half of a ** pair
            if (marker.length() == 1 && hit + 1 < s.length()
                    && s.charAt(hit + 1) == marker.charAt(0)) { idx = hit + 2; continue; }
            if (hit > from && s.charAt(hit - 1) == '\\') { idx = hit + marker.length(); continue; }
            return hit;
        }
        return -1;
    }
    /** Plain-text view of Markdown (symbols stripped) for tests/fallbacks. */
    public static String markdownPlainText(String md) {
        StringBuilder sb = new StringBuilder();
        for (MdBlock b : parseMarkdown(md)) {
            if (b.type == MD_HR) continue;
            if (b.type == MD_TABLE) {
                for (List<String> row : b.rows) {
                    for (int k = 0; k < row.size(); k++) {
                        if (k > 0) sb.append(" | ");
                        sb.append(inlinePlain(row.get(k)));
                    }
                    sb.append('\n');
                }
                continue;
            }
            sb.append(inlinePlain(b.text)).append('\n');
        }
        return sb.toString().trim();
    }
    private static String inlinePlain(String s) {
        StringBuilder sb = new StringBuilder();
        for (MdRun r : parseInline(s)) sb.append(r.text);
        return sb.toString();
    }

    // ---------- v0.19: offline transcription (sherpa-onnx SenseVoiceSmall) ----------
    // Local, free transcription: sherpa-onnx v1.12.34 native libs (arm64-v8a
    // only) + SenseVoiceSmall int8 model downloaded in-app (~240MB, not in
    // the APK). Pure logic here: audio conversion, VAD segmentation, token
    // timestamps -> cues, model download state/size validation.
    public static final String SUBTITLE_SOURCE_CLOUD = "cloud";
    public static final String SUBTITLE_SOURCE_OFFLINE = "offline";
    public static final int OFFLINE_SAMPLE_RATE = 16000;
    /** v0.22: SenseVoice language; "en" default stops intro music being
     *  misheard as Japanese kana, "" = auto-detect. */
    public static final String OFFLINE_LANGUAGE_EN = "en";
    public static final String OFFLINE_LANGUAGE_AUTO = "";
    public static String normalizeOfflineLanguage(String v) {
        return "auto".equals(v) || OFFLINE_LANGUAGE_AUTO.equals(v)
            ? OFFLINE_LANGUAGE_AUTO : OFFLINE_LANGUAGE_EN;
    }
    /** Max seconds fed to the recognizer in one segment. */
    public static final int OFFLINE_MAX_SEGMENT_SEC = 25;
    public static final String OFFLINE_MODEL_FILE = "model.int8.onnx";
    public static final String OFFLINE_TOKENS_FILE = "tokens.txt";
    public static final long OFFLINE_MODEL_BYTES = 239233841L;
    public static final long OFFLINE_TOKENS_BYTES = 315894L;
    // v0.20: exact SHA-256 of the model files (HF LFS oid for the model;
    // tokens hashed from the official repo file). Size alone cannot catch
    // a same-size corrupted/spliced download, and feeding a corrupt model
    // to sherpa-onnx aborts natively (uncaught C++ exception in JNI
    // newFromFile), so the app verifies the hash before loading.
    public static final String OFFLINE_MODEL_SHA256 =
        "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51";
    public static final String OFFLINE_TOKENS_SHA256 =
        "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc";
    /** Expected SHA-256 (lowercase hex) for an offline model file name. */
    public static String offlineExpectedSha256(String fileName) {
        return OFFLINE_TOKENS_FILE.equals(fileName)
            ? OFFLINE_TOKENS_SHA256 : OFFLINE_MODEL_SHA256;
    }
    /** True when an actual SHA-256 hex string matches the expected one. */
    public static boolean offlineSha256Ok(String actualHex, String fileName) {
        return actualHex != null
            && offlineExpectedSha256(fileName).equalsIgnoreCase(actualHex.trim());
    }
    // v0.20 offline step breadcrumb: the offline engine runs in a separate
    // process; before each risky step it records "step|epochMs|detail" to a
    // file so a native crash still tells the main process where it died.
    public static final String OFFLINE_STEP_START = "start";
    public static final String OFFLINE_STEP_VERIFY = "verify_model";
    public static final String OFFLINE_STEP_LOAD_ORT = "load_onnxruntime";
    public static final String OFFLINE_STEP_LOAD_JNI = "load_sherpa_jni";
    public static final String OFFLINE_STEP_DECODE = "decode_audio";
    public static final String OFFLINE_STEP_SEGMENT = "segment_audio";
    public static final String OFFLINE_STEP_LOAD_MODEL = "load_model";
    public static final String OFFLINE_STEP_RECOGNIZE = "recognize";
    public static final String OFFLINE_STEP_DONE = "done";
    public static String offlineBreadcrumb(String step, long epochMs, String detail) {
        String d = detail == null ? "" : detail.replace('|', '/').replace('\n', ' ');
        return step + "|" + epochMs + "|" + d;
    }
    /** Parse a breadcrumb line into {step, epochMs, detail}; null if invalid. */
    public static String[] parseOfflineBreadcrumb(String line) {
        if (line == null) return null;
        String[] p = line.trim().split("\\|", 3);
        if (p.length < 2 || p[0].isEmpty()) return null;
        try { Long.parseLong(p[1]); } catch (NumberFormatException e) { return null; }
        return new String[]{p[0], p[1], p.length > 2 ? p[2] : ""};
    }
    /** Human-readable (Chinese) label for an offline breadcrumb step. */
    public static String offlineStepLabel(String step) {
        if (step == null) return "未知步骤";
        switch (step) {
            case OFFLINE_STEP_START: return "启动离线引擎";
            case OFFLINE_STEP_VERIFY: return "校验模型文件";
            case OFFLINE_STEP_LOAD_ORT: return "加载 onnxruntime 库";
            case OFFLINE_STEP_LOAD_JNI: return "加载 sherpa-onnx 库";
            case OFFLINE_STEP_DECODE: return "解码音频";
            case OFFLINE_STEP_SEGMENT: return "语音分段";
            case OFFLINE_STEP_LOAD_MODEL: return "加载离线模型";
            case OFFLINE_STEP_RECOGNIZE: return "离线识别";
            case OFFLINE_STEP_DONE: return "已完成";
            default: return step;
        }
    }
    /**
     * v0.21: 2s synthetic self-test audio at 16kHz (440/660Hz tone bursts
     * with silence gaps, amplitude 0.3). Feeding it through the real
     * recognizer exercises native load + model load + decode — the exact
     * path that SIGILL-crashed on Snapdragon 8 Elite Gen 5 with the old
     * ONNX Runtime — without needing a bundled speech file.
     */
    public static float[] selfTestSamples() {
        float[] out = new float[OFFLINE_SAMPLE_RATE * 2];
        for (int i = 0; i < out.length; i++) {
            double t = i / (double) OFFLINE_SAMPLE_RATE;
            double freq = t < 0.7 ? 440 : (t < 1.0 ? 0 : (t < 1.7 ? 660 : 0));
            out[i] = freq == 0 ? 0f
                : (float) (0.3 * Math.sin(2 * Math.PI * freq * t));
        }
        return out;
    }
    public static final long OFFLINE_TOTAL_BYTES = OFFLINE_MODEL_BYTES + OFFLINE_TOKENS_BYTES;
    private static final String OFFLINE_REPO =
        "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17/resolve/main/";

    /** Download sources for a model file: hf-mirror first, huggingface fallback. */
    public static String[] offlineDownloadUrls(String fileName) {
        return new String[]{
            "https://hf-mirror.com/" + OFFLINE_REPO + fileName,
            "https://huggingface.co/" + OFFLINE_REPO + fileName};
    }
    public static long offlineExpectedBytes(String fileName) {
        return OFFLINE_TOKENS_FILE.equals(fileName) ? OFFLINE_TOKENS_BYTES : OFFLINE_MODEL_BYTES;
    }
    /** True when the device ABI list contains arm64-v8a (native libs are arm64 only). */
    public static boolean isArm64Supported(String[] abis) {
        if (abis == null) return false;
        for (String a : abis) if ("arm64-v8a".equals(a)) return true;
        return false;
    }
    public static boolean offlineFileSizeOk(long actualBytes, long expectedBytes) {
        return actualBytes == expectedBytes && expectedBytes > 0;
    }
    public static boolean offlineModelReady(long modelBytes, long tokensBytes) {
        return offlineFileSizeOk(modelBytes, OFFLINE_MODEL_BYTES)
            && offlineFileSizeOk(tokensBytes, OFFLINE_TOKENS_BYTES);
    }
    /**
     * Model state from on-disk sizes (-1/0 = absent):
     * ready / corrupt (a final file exists with the wrong size) /
     * partial (a .part download exists, resumable) / missing.
     */
    public static String offlineModelState(long modelBytes, long tokensBytes, long partBytes) {
        if (offlineModelReady(modelBytes, tokensBytes)) return "ready";
        if ((modelBytes > 0 && modelBytes != OFFLINE_MODEL_BYTES)
                || (tokensBytes > 0 && tokensBytes != OFFLINE_TOKENS_BYTES))
            return "corrupt";
        if (partBytes > 0 || modelBytes > 0 || tokensBytes > 0) return "partial";
        return "missing";
    }
    /** 0..100 download percent, clamped; unknown total -> 0. */
    public static int offlineDownloadPercent(long doneBytes, long totalBytes) {
        if (totalBytes <= 0) return 0;
        long pct = doneBytes * 100 / totalBytes;
        return (int) Math.max(0, Math.min(100, pct));
    }

    /** Mix interleaved float PCM down to mono (average of channels). */
    public static float[] mixDownToMono(float[] interleaved, int channels) {
        if (interleaved == null || interleaved.length == 0) return new float[0];
        int ch = Math.max(1, channels);
        if (ch == 1) return interleaved.clone();
        int frames = interleaved.length / ch;
        float[] out = new float[frames];
        for (int i = 0; i < frames; i++) {
            float sum = 0;
            for (int c = 0; c < ch; c++) sum += interleaved[i * ch + c];
            out[i] = sum / ch;
        }
        return out;
    }
    /** Interleaved PCM16 -> mono float in [-1, 1]. */
    public static float[] pcm16ToMonoFloat(short[] interleaved, int channels) {
        if (interleaved == null || interleaved.length == 0) return new float[0];
        int ch = Math.max(1, channels);
        int frames = interleaved.length / ch;
        float[] out = new float[frames];
        for (int i = 0; i < frames; i++) {
            int sum = 0;
            for (int c = 0; c < ch; c++) sum += interleaved[i * ch + c];
            out[i] = (sum / (float) ch) / 32768f;
        }
        return out;
    }
    /** Linear-interpolation resample; same rate returns a copy. */
    public static float[] resampleLinear(float[] in, int inRate, int outRate) {
        if (in == null || in.length == 0) return new float[0];
        if (inRate <= 0 || outRate <= 0 || inRate == outRate) return in.clone();
        int outLen = Math.max(1, (int) Math.round((double) in.length * outRate / inRate));
        float[] out = new float[outLen];
        double step = (double) inRate / outRate;
        for (int i = 0; i < outLen; i++) {
            double pos = i * step;
            int idx = (int) pos;
            if (idx >= in.length - 1) { out[i] = in[in.length - 1]; continue; }
            double frac = pos - idx;
            out[i] = (float) (in[idx] * (1 - frac) + in[idx + 1] * frac);
        }
        return out;
    }
    /**
     * v0.20 incremental linear resampler: feed mono chunks at the input
     * rate, get 16kHz (or any output rate) chunks back, without ever
     * holding the whole input-rate signal plus a resampled copy in memory
     * (the old whole-file decode peaked at ~6x the 16kHz size and could
     * OOM / get the process killed on long files). Output matches
     * resampleLinear closely (same interpolation, chunk-boundary safe).
     */
    public static final class Resampler {
        private final int inRate, outRate;
        private final double step; // input samples per output sample
        private double nextPos = 0; // absolute input position of next output
        private long inSeen = 0;    // total input samples fed so far
        private float prev = 0;     // last input sample of previous chunk
        private boolean hasPrev = false;
        public Resampler(int inRate, int outRate) {
            this.inRate = inRate <= 0 ? outRate : inRate;
            this.outRate = outRate;
            this.step = (double) this.inRate / outRate;
        }
        /** Feed one mono chunk; returns the resampled chunk (may be empty). */
        public float[] feed(float[] chunk) {
            if (chunk == null || chunk.length == 0) return new float[0];
            if (inRate == outRate) { inSeen += chunk.length; return chunk.clone(); }
            // virtual buffer: [prev] + chunk, absolute index of buffer[0]
            long base = hasPrev ? inSeen - 1 : inSeen;
            int bufLen = chunk.length + (hasPrev ? 1 : 0);
            java.util.ArrayList<Float> out = new java.util.ArrayList<>();
            while (true) {
                long idx = (long) Math.floor(nextPos);
                int local = (int) (idx - base);
                if (local + 1 >= bufLen) break; // need one more input sample
                float a = local == 0 && hasPrev ? prev : chunk[local - (hasPrev ? 1 : 0)];
                int localB = local + 1;
                float b = chunk[localB - (hasPrev ? 1 : 0)];
                double frac = nextPos - idx;
                out.add((float) (a * (1 - frac) + b * frac));
                nextPos += step;
            }
            prev = chunk[chunk.length - 1];
            hasPrev = true;
            inSeen += chunk.length;
            float[] r = new float[out.size()];
            for (int i = 0; i < r.length; i++) r[i] = out.get(i);
            return r;
        }
        /** Flush the tail (last output samples clamped to the final sample). */
        public float[] finish() {
            if (inRate == outRate || inSeen == 0) return new float[0];
            long totalOut = Math.max(1, Math.round((double) inSeen * outRate / inRate));
            java.util.ArrayList<Float> out = new java.util.ArrayList<>();
            long produced = Math.round(nextPos / step);
            while (produced < totalOut) { out.add(prev); produced++; }
            float[] r = new float[out.size()];
            for (int i = 0; i < r.length; i++) r[i] = out.get(i);
            return r;
        }
    }
    /** Interleaved float PCM at any rate/channels -> 16kHz mono float. */
    public static float[] convertTo16kMono(float[] interleaved, int channels, int sampleRate) {
        return resampleLinear(mixDownToMono(interleaved, channels),
            sampleRate, OFFLINE_SAMPLE_RATE);
    }

    /** One VAD segment in 16kHz samples [startSample, endSample). */
    public static final class AudioSegment {
        public int startSample, endSample;
        public AudioSegment(int s, int e) { startSample = s; endSample = e; }
        public double startSec() { return startSample / (double) OFFLINE_SAMPLE_RATE; }
        public double endSec() { return endSample / (double) OFFLINE_SAMPLE_RATE; }
        public double durationSec() { return (endSample - startSample) / (double) OFFLINE_SAMPLE_RATE; }
    }

    /**
     * Energy VAD segmentation of 16kHz mono audio: 20ms frames, adaptive
     * RMS threshold, gaps up to 0.6s bridged, 0.2s padding, segments capped
     * at ~25s by cutting at the quietest frame in the 15-25s window.
     * Segments never overlap and stay inside the audio. All-silence (or
     * near-silence) input yields an empty list.
     */
    public static List<AudioSegment> segmentAudio(float[] samples) {
        List<AudioSegment> out = new ArrayList<>();
        if (samples == null || samples.length == 0) return out;
        final int frame = OFFLINE_SAMPLE_RATE / 50; // 20ms = 320 samples
        int frames = (samples.length + frame - 1) / frame;
        double[] rms = new double[frames];
        double maxRms = 0;
        for (int f = 0; f < frames; f++) {
            int from = f * frame, to = Math.min(samples.length, from + frame);
            double acc = 0;
            for (int i = from; i < to; i++) acc += (double) samples[i] * samples[i];
            rms[f] = Math.sqrt(acc / Math.max(1, to - from));
            if (rms[f] > maxRms) maxRms = rms[f];
        }
        if (maxRms < 0.003) return out; // silence / nothing to recognize
        // v0.22: slightly higher floor so quiet intro music/noise is less
        // likely to become a segment (garbage cues are filtered later too)
        double threshold = Math.max(0.005, Math.min(0.02, maxRms * 0.12)); // v0.29: quieter speech kept
        boolean[] voiced = new boolean[frames];
        for (int f = 0; f < frames; f++) voiced[f] = rms[f] > threshold;
        // bridge short silence gaps (<=0.4s) inside speech; wider gaps
        // stay split so periodic thumps (footsteps) never chain together
        int gap = 0, gapStart = -1;
        for (int f = 0; f < frames; f++) {
            if (!voiced[f]) { if (gap == 0) gapStart = f; gap++; }
            else {
                if (gapStart > 0 && gap <= 20)
                    for (int g = gapStart; g < f; g++) voiced[g] = true;
                gap = 0; gapStart = -1;
            }
        }
        // voiced runs -> padded segments, merging overlaps
        final int pad = 15; // 0.3s (v0.29 onset padding)
        int f = 0;
        while (f < frames) {
            if (!voiced[f]) { f++; continue; }
            int start = f;
            while (f < frames && voiced[f]) f++;
            int end = f; // exclusive, in frames
            if (end - start < 8) continue; // <160ms blip: ignore (v0.29; thumps stay out)
            int sSample = Math.max(0, (start - pad) * frame);
            int eSample = Math.min(samples.length, (end + pad) * frame);
            if (!out.isEmpty() && sSample <= out.get(out.size() - 1).endSample) {
                AudioSegment prev = out.get(out.size() - 1);
                prev.endSample = Math.max(prev.endSample, eSample);
            } else {
                out.add(new AudioSegment(sSample, eSample));
            }
        }
        // cap each segment at ~25s, cutting at the quietest frame available
        List<AudioSegment> capped = new ArrayList<>();
        int maxSamples = OFFLINE_MAX_SEGMENT_SEC * OFFLINE_SAMPLE_RATE;
        for (AudioSegment seg : out) {
            int start = seg.startSample;
            while (seg.endSample - start > maxSamples) {
                int loFrame = (start + 15 * OFFLINE_SAMPLE_RATE) / frame;
                int hiFrame = Math.min(frames - 1, (start + maxSamples) / frame);
                int bestFrame = hiFrame;
                double bestRms = Double.MAX_VALUE;
                for (int cf = Math.max(0, loFrame); cf <= hiFrame; cf++) {
                    if (rms[cf] < bestRms) { bestRms = rms[cf]; bestFrame = cf; }
                }
                int cut = Math.max(start + frame, Math.min(seg.endSample - frame, bestFrame * frame));
                capped.add(new AudioSegment(start, cut));
                start = cut;
            }
            if (seg.endSample > start) capped.add(new AudioSegment(start, seg.endSample));
        }
        return capped;
    }

    /** True for SenseVoice special tokens like <|en|>, <|Speech|>, <|woitn|>. */
    public static boolean isSenseVoiceTag(String token) {
        if (token == null) return false;
        String t = token.trim();
        return t.startsWith("<|") && t.endsWith("|>");
    }
    /**
     * Join SentencePiece-style tokens into text: a leading '▁' (U+2581)
     * marks a word start, continuation pieces and punctuation attach
     * without a space, special tags are dropped.
     */
    public static String joinTokens(String[] tokens) {
        if (tokens == null) return "";
        StringBuilder sb = new StringBuilder();
        for (String raw : tokens) {
            if (raw == null) continue;
            String t = raw.trim();
            if (t.isEmpty() || isSenseVoiceTag(t)) continue;
            boolean wordStart = t.startsWith("▁") || raw.startsWith(" ");
            t = t.replace("▁", " ").trim();
            if (t.isEmpty()) continue;
            if (sb.length() == 0) sb.append(t);
            else if (wordStart) sb.append(' ').append(t);
            else sb.append(t);
        }
        return cleanTranscriptionText(sb.toString());
    }

    private static boolean tokenEndsSentence(String joinedSoFar, String token) {
        String t = token == null ? "" : token.trim();
        while (t.length() > 1 && "\"'”’)]}".indexOf(t.charAt(t.length() - 1)) >= 0)
            t = t.substring(0, t.length() - 1);
        if (t.isEmpty()) return false;
        char c = t.charAt(t.length() - 1);
        if (c == '!' || c == '?' || c == '。' || c == '！' || c == '？') return true;
        if (c != '.') return false;
        // decimals and abbreviations do not end a sentence
        String lower = joinedSoFar.toLowerCase(java.util.Locale.US);
        String lastTok = lower.substring(lower.lastIndexOf(' ') + 1);
        if (lastTok.equals("mr.") || lastTok.equals("mrs.") || lastTok.equals("ms.")
                || lastTok.equals("dr.") || lastTok.equals("prof.") || lastTok.equals("sr.")
                || lastTok.equals("jr.") || lastTok.equals("vs.") || lastTok.equals("etc.")
                || lower.endsWith(" e.g.") || lower.endsWith(" i.e.")
                || lower.endsWith(" u.s.") || lower.endsWith(" u.k.")
                || lower.endsWith(" a.m.") || lower.endsWith(" p.m.")) return false;
        // single-letter initial ("J.") and decimals ("3.") do not split
        String core = lastTok.substring(0, lastTok.length() - 1);
        if (core.length() == 1 && Character.isUpperCase(core.charAt(0))) return false;
        if (core.matches("\\d+")) return false;
        return true;
    }

    /**
     * v0.24: normalize Silero VAD speech spans (raw [startSample,
     * endSample) pairs at 16kHz) into recognizer segments: drop spans
     * shorter than 120ms, pad 300ms before / 200ms after so word
     * onsets after a ringtone/music survive (v0.29: 150ms clipped
     * first words), merge spans separated by <=0.8s (one utterance), cap at ~25s by
     * splitting long spans. Non-speech (footsteps, phone ring, music)
     * never becomes a span in the first place: Silero VAD returns no
     * segment for it, unlike the old energy VAD.
     */
    public static List<AudioSegment> normalizeVadSegments(
            List<long[]> rawSpans, int totalSamples) {
        List<AudioSegment> out = new ArrayList<>();
        if (rawSpans == null || totalSamples <= 0) return out;
        List<long[]> spans = new ArrayList<>();
        for (long[] sp : rawSpans) {
            if (sp == null || sp.length < 2) continue;
            long a = Math.max(0, Math.min(sp[0], totalSamples));
            long b = Math.max(a, Math.min(sp[1], totalSamples));
            if (b - a >= OFFLINE_SAMPLE_RATE * 12 / 100) spans.add(new long[]{a, b}); // >=120ms (v0.29)
        }
        spans.sort((x, y) -> Long.compare(x[0], y[0]));
        final int padStart = OFFLINE_SAMPLE_RATE * 30 / 100; // 300ms onset (v0.29)
        final int padEnd = OFFLINE_SAMPLE_RATE * 20 / 100;   // 200ms tail
        final int mergeGap = OFFLINE_SAMPLE_RATE * 8 / 10;   // 0.8s (v0.29)
        final int maxSamples = OFFLINE_MAX_SEGMENT_SEC * OFFLINE_SAMPLE_RATE;
        for (long[] sp : spans) {
            int s = (int) Math.max(0, sp[0] - padStart);
            int e = (int) Math.min(totalSamples, sp[1] + padEnd);
            if (!out.isEmpty() && s - out.get(out.size() - 1).endSample <= mergeGap) {
                AudioSegment prev = out.get(out.size() - 1);
                prev.endSample = Math.max(prev.endSample, e);
            } else {
                out.add(new AudioSegment(s, e));
            }
        }
        List<AudioSegment> capped = new ArrayList<>();
        for (AudioSegment seg : out) {
            int start = seg.startSample;
            while (seg.endSample - start > maxSamples) {
                capped.add(new AudioSegment(start, start + maxSamples));
                start += maxSamples;
            }
            if (seg.endSample > start) capped.add(new AudioSegment(start, seg.endSample));
        }
        return capped;
    }


    /**
     * v0.29 rescue pass for missed sentences: Silero VAD can swallow a
     * quiet/fast sentence tight after a phone ring or under music
     * (englishpod_B0002pr lost a whole sentence, the previous cue kept
     * only its tail "speaking, how I help you?"). Regions the VAD did
     * NOT cover are re-examined with a lower energy threshold; runs of
     * sound there become rescue segments fed to the recognizer a second
     * time, and acceptRescueCues() keeps only complete-sentence results
     * — ring/music/footstep runs recognize as filler and are rejected,
     * so non-speech still never enters the subtitles. Rescue segments
     * never overlap VAD speech, are capped in count/total length, and
     * long intro/outro music is only examined near the speech.
     */
    public static List<AudioSegment> rescueSegments(float[] samples,
            List<AudioSegment> speech) {
        List<AudioSegment> out = new ArrayList<>();
        if (samples == null || samples.length == 0) return out;
        final int frame = OFFLINE_SAMPLE_RATE / 50; // 20ms
        int frames = (samples.length + frame - 1) / frame;
        double[] rms = new double[frames];
        double maxRms = 0;
        for (int f = 0; f < frames; f++) {
            int from = f * frame, to = Math.min(samples.length, from + frame);
            double acc = 0;
            for (int i = from; i < to; i++) acc += (double) samples[i] * samples[i];
            rms[f] = Math.sqrt(acc / Math.max(1, to - from));
            if (rms[f] > maxRms) maxRms = rms[f];
        }
        if (maxRms < 0.003) return out;
        double threshold = Math.max(0.006, Math.min(0.025, maxRms * 0.08));
        boolean[] covered = new boolean[frames];
        if (speech != null) for (AudioSegment seg : speech) {
            int a = Math.max(0, seg.startSample / frame);
            int b = Math.min(frames, (seg.endSample + frame - 1) / frame);
            for (int f = a; f < b; f++) covered[f] = true;
        }
        // only examine uncovered audio within 20s of speech (or the whole
        // file when VAD found nothing), so long music beds are skipped
        boolean[] nearSpeech = new boolean[frames];
        if (speech == null || speech.isEmpty()) {
            java.util.Arrays.fill(nearSpeech, true);
        } else {
            int reach = 20 * 50; // 20s in frames
            for (AudioSegment seg : speech) {
                int a = Math.max(0, seg.startSample / frame - reach);
                int b = Math.min(frames, seg.endSample / frame + reach);
                for (int f = a; f < b; f++) nearSpeech[f] = true;
            }
        }
        boolean[] loud = new boolean[frames];
        for (int f = 0; f < frames; f++)
            loud[f] = !covered[f] && nearSpeech[f] && rms[f] > threshold;
        // bridge <=0.4s dips inside a run (word gaps), keep runs >=0.35s
        int gap = 0, gapStart = -1;
        for (int f = 0; f < frames; f++) {
            if (!loud[f]) { if (gap == 0) gapStart = f; gap++; }
            else {
                if (gapStart > 0 && gap <= 20)
                    for (int g = gapStart; g < f; g++)
                        if (!covered[g]) loud[g] = true;
                gap = 0; gapStart = -1;
            }
        }
        final int padStart = 15, padEnd = 10; // frames: 300ms / 200ms
        long totalRescueSamples = 0;
        int f = 0;
        while (f < frames && out.size() < 60) {
            if (!loud[f]) { f++; continue; }
            int start = f;
            while (f < frames && loud[f]) f++;
            int end = f;
            if (end - start < 18) continue; // <0.35s: a thump/ring blip
            int sSample = Math.max(0, (start - padStart) * frame);
            int eSample = Math.min(samples.length, (end + padEnd) * frame);
            // padding must not reach into VAD speech (duplicate words)
            if (speech != null) for (AudioSegment seg : speech) {
                if (sSample < seg.endSample && eSample > seg.startSample) {
                    if (seg.endSample <= start * frame)
                        sSample = Math.max(sSample, seg.endSample);
                    else if (seg.startSample >= end * frame)
                        eSample = Math.min(eSample, seg.startSample);
                }
            }
            if (eSample - sSample < OFFLINE_SAMPLE_RATE / 3) continue;
            // cap one rescue segment at 12s (a sentence, not a music bed)
            int maxSamples = 12 * OFFLINE_SAMPLE_RATE;
            while (eSample - sSample > maxSamples && out.size() < 60) {
                out.add(new AudioSegment(sSample, sSample + maxSamples));
                totalRescueSamples += maxSamples;
                sSample += maxSamples;
            }
            if (eSample > sSample && out.size() < 60) {
                out.add(new AudioSegment(sSample, eSample));
                totalRescueSamples += eSample - sSample;
            }
            if (totalRescueSamples > 180L * OFFLINE_SAMPLE_RATE) break;
        }
        return out;
    }

    /**
     * v0.29: keep rescue-recognition cues only when they look like a
     * complete spoken sentence (>=3 words, or a 2-word question/
     * greeting), at a plausible speech rate, not filler/fragment/
     * garbage, and not duplicating/overlapping an existing cue.
     * Pure ring/music/footsteps recognize as filler ("The."/"Yeah.")
     * and are rejected here.
     */
    public static List<Cue> acceptRescueCues(List<Cue> rescue, List<Cue> existing) {
        List<Cue> out = new ArrayList<>();
        if (rescue == null) return out;
        for (Cue q : rescue) {
            if (q == null || isGarbageCueText(q.text) || isFragmentCue(q)
                    || isHallucinationFillerCue(q)) continue;
            int words = wordCount(q.text);
            String t = q.text.trim();
            boolean complete = words >= 3
                || (words == 2 && (t.endsWith("?") || t.endsWith("!")
                    || isGreetingCue(q)));
            if (!complete) continue;
            long dur = Math.max(1, q.endMs - q.startMs);
            double wpm = words * 60000.0 / dur;
            if (dur < 400 || wpm > 340 || wpm < 35) continue;
            boolean duplicate = false;
            if (existing != null) for (Cue e : existing) {
                long overlap = Math.min(q.endMs, e.endMs)
                    - Math.max(q.startMs, e.startMs);
                if (overlap > dur / 2) { duplicate = true; break; }
                String ek = cueWordKey(e.text), qk = cueWordKey(q.text);
                if (!qk.isEmpty() && (ek.equals(qk) || ek.contains(qk))
                        && Math.abs(e.startMs - q.startMs) < 8000) {
                    duplicate = true; break;
                }
            }
            if (!duplicate) out.add(q);
        }
        return out;
    }

    /** Merge accepted rescue cues into the main list, sorted, non-overlapping. */
    public static List<Cue> mergeRescueCues(List<Cue> main, List<Cue> rescue) {
        List<Cue> out = new ArrayList<>();
        if (main != null) out.addAll(main);
        if (rescue != null) out.addAll(rescue);
        out.sort((a, b) -> a.startMs != b.startMs
            ? Long.compare(a.startMs, b.startMs) : Long.compare(a.endMs, b.endMs));
        for (int i = 0; i + 1 < out.size(); i++) {
            Cue cur = out.get(i), next = out.get(i + 1);
            if (cur.endMs > next.startMs)
                cur.endMs = Math.max(cur.startMs + 200, next.startMs);
        }
        return out;
    }

    /**
     * Map one recognizer segment (tokens + per-token timestamps in seconds,
     * relative to the segment) to one-sentence-per-cue subtitles on the
     * whole-file timeline (offsetSec added). Sentence boundaries follow
     * end punctuation; over-long runs break at clause punctuation once
     * they pass ~22 words / ~8s; tiny fragments merge into the previous
     * cue. Cue times come from token timestamps. When tokens/timestamps
     * are unusable, falls back to estimating from the plain text over the
     * segment span.
     */
    public static List<Cue> cuesFromTokens(String[] tokens, float[] timestamps,
            float[] durations, double offsetSec, double segmentEndSec, String fallbackText) {
        List<Cue> out = new ArrayList<>();
        int n = tokens == null ? 0 : tokens.length;
        boolean usable = n > 0 && timestamps != null && timestamps.length >= n;
        if (!usable) {
            String text = cleanTranscriptionText(fallbackText == null ? "" : fallbackText);
            if (text.isEmpty()) return out;
            if (isGarbageCueText(text)) return out; // v0.22
            long spanMs = Math.max(1000, Math.round((segmentEndSec - offsetSec) * 1000));
            for (Cue q : estimateCuesFromText(text, spanMs))
                out.add(new Cue(q.startMs + Math.round(offsetSec * 1000),
                    q.endMs + Math.round(offsetSec * 1000), q.text));
            return out;
        }
        // group token indexes into sentences
        List<List<Integer>> groups = new ArrayList<>();
        List<Integer> cur = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            String t = tokens[i] == null ? "" : tokens[i].trim();
            if (t.isEmpty() || isSenseVoiceTag(t)) continue;
            cur.add(i);
            // over-long run: retroactively break at the last clause boundary
            if (wordCount(joinTokens(pickTokens(tokens, cur))) > SEG_MAX_WORDS) {
                int splitAt = -1;
                for (int k = cur.size() - 2; k >= 7; k--) {
                    String ct = tokens[cur.get(k)] == null ? "" : tokens[cur.get(k)].trim();
                    if (ct.endsWith(",") || ct.endsWith(";") || ct.endsWith(":")
                            || ct.endsWith("，") || ct.endsWith("；")) { splitAt = k; break; }
                }
                if (splitAt > 0) {
                    groups.add(new ArrayList<>(cur.subList(0, splitAt + 1)));
                    cur = new ArrayList<>(cur.subList(splitAt + 1, cur.size()));
                }
            }
            String joined = joinTokens(pickTokens(tokens, cur));
            int words = wordCount(joined);
            double spanSec = timestamps[i] - timestamps[cur.get(0)];
            boolean clauseBreak = (t.endsWith(",") || t.endsWith(";") || t.endsWith(":")
                    || t.endsWith("，") || t.endsWith("；"))
                && (words >= SEG_MAX_WORDS || (spanSec >= 8 && words >= 10));
            boolean hardBreak = words >= SEG_MAX_WORDS + 10 || spanSec >= 12;
            if (tokenEndsSentence(joined, t) || clauseBreak || hardBreak) {
                groups.add(cur);
                cur = new ArrayList<>();
            }
        }
        if (!cur.isEmpty()) groups.add(cur);
        for (List<Integer> g : groups) {
            String text = joinTokens(pickTokens(tokens, g));
            if (text.isEmpty() || isGarbageCueText(text)) continue; // v0.22
            int first = g.get(0), last = g.get(g.size() - 1);
            // v0.29: cue start = first token time minus 150ms lead-in so
            // tap-to-play does not clip the first phoneme (token times
            // sit slightly after the true onset); lead only into the
            // silence gap, never back into the previous sentence.
            long tokenStartMs = Math.round((offsetSec + timestamps[first]) * 1000);
            Cue prev = out.isEmpty() ? null : out.get(out.size() - 1);
            long startMs = Math.max(0, tokenStartMs - CUE_LEAD_IN_MS);
            if (prev != null) startMs = Math.max(startMs,
                Math.min(tokenStartMs, prev.endMs));
            double endSec;
            if (durations != null && durations.length > last && durations[last] > 0)
                endSec = offsetSec + timestamps[last] + durations[last];
            else if (last + 1 < n && timestamps[last + 1] > timestamps[last])
                // next token may start after a pause: cap the tail so
                // loop-one does not play silence / the next onset
                endSec = Math.min(offsetSec + timestamps[last] + 0.4,
                    offsetSec + timestamps[last + 1]);
            else
                endSec = Math.min(offsetSec + timestamps[last] + 0.4,
                    Math.max(segmentEndSec, offsetSec + timestamps[last] + 0.3));
            long endMs = Math.round(endSec * 1000);
            if (endMs <= startMs) endMs = startMs + 300;
            // merge tiny fragments into the previous cue (small gap only;
            // v0.29: 1.2s, a short answer after a pause stays its own cue)
            if (prev != null && isFragment(text) && startMs - prev.endMs <= 1200
                    && wordCount(prev.text) + wordCount(text) <= SEG_MAX_WORDS + 4) {
                prev.text = prev.text.trim() + " " + text;
                prev.endMs = Math.max(prev.endMs, endMs);
                continue;
            }
            if (prev != null && startMs < prev.endMs) {
                // keep the timeline monotonic and non-overlapping
                prev.endMs = Math.max(prev.startMs + 200, startMs);
                if (endMs <= startMs) endMs = startMs + 300;
            }
            out.add(new Cue(Math.max(0, startMs), endMs, text));
        }
        if (out.isEmpty()) {
            // tokens were all tags/empty: try the plain-text fallback once
            return cuesFromTokens(null, null, null, offsetSec, segmentEndSec, fallbackText);
        }
        return out;
    }
    private static String[] pickTokens(String[] tokens, List<Integer> idx) {
        String[] out = new String[idx.size()];
        for (int i = 0; i < idx.size(); i++) out[i] = tokens[idx.get(i)];
        return out;
    }

    // ---------- v0.25: vocab book + spaced repetition (SM-2) ----------
    /**
     * One saved word with its panorama card content and SRS state.
     * Replaces the old bare word set; legacy words migrate in as new
     * entries due immediately, keeping their known/unknown tallies.
     */
    public static final class VocabEntry {
        public String word = "";
        public long addedMs = 0;
        // where it was collected (for jump-back to the source sentence)
        public String sourceItemId = "", sourceTitle = "";
        public String sentence = "", sentenceZh = "";
        public long cueStartMs = -1;
        // panorama card content (AI-generated once, cached locally)
        public String phoneticUk = "", phoneticUs = "", pos = "";
        public String meaning = "", contextMeaning = "";
        public final List<String> collocations = new ArrayList<>();
        public String exampleEn = "", exampleZh = "";
        public String roots = "", mnemonic = "", synonyms = "", antonyms = "";
        public String forms = "", imageKeyword = "";
        // SM-2 state
        public int reps = 0;          // successful reviews in a row chain
        public int lapses = 0;        // times forgotten
        public int correct = 0, wrong = 0;
        public double ease = 2.5;     // SM-2 easiness factor, floor 1.3
        public int intervalDays = 0;  // current interval; 0 = new/relearn
        public long dueMs = 0;        // next review time; 0 = due now
        public long lastReviewMs = 0;
        public boolean hasCard() { return !meaning.isEmpty(); }
        public boolean hasDetail() {
            return !roots.isEmpty() || !mnemonic.isEmpty() || !synonyms.isEmpty()
                || !forms.isEmpty();
        }
    }

    public static final int GRADE_FORGOT = 0, GRADE_VAGUE = 1,
        GRADE_GOOD = 2, GRADE_EASY = 3;
    public static final long DAY_MS = 86400000L;

    /**
     * SM-2 review update. Grades: 0 忘了 / 1 模糊 / 2 记得 / 3 熟练.
     * Forgot -> relearn in 10 minutes, ease drops. Otherwise intervals
     * grow 1d -> 3d -> interval*ease (模糊 grows slower, 熟练 faster),
     * giving the classic 1/2/4/7/15/30-day forgetting-curve ladder.
     * Returns the new due time (also stored on the entry).
     */
    public static long srsReview(VocabEntry e, int grade, long nowMs) {
        int quality = grade == GRADE_FORGOT ? 1 : grade == GRADE_VAGUE ? 3
            : grade == GRADE_EASY ? 5 : 4;
        e.lastReviewMs = nowMs;
        if (grade == GRADE_FORGOT) {
            e.lapses++;
            e.wrong++;
            e.reps = 0;
            e.intervalDays = 0;
            e.ease = Math.max(1.3, e.ease - 0.2);
            e.dueMs = nowMs + 10 * 60000L; // relearn this session-ish
            return e.dueMs;
        }
        e.correct++;
        e.reps++;
        double ef = e.ease + (0.1 - (5 - quality) * (0.08 + (5 - quality) * 0.02));
        e.ease = Math.max(1.3, Math.min(2.8, ef));
        int prev = e.intervalDays;
        int next;
        if (prev <= 0) next = grade == GRADE_VAGUE ? 1 : grade == GRADE_EASY ? 3 : 2;
        else if (prev == 1) next = grade == GRADE_VAGUE ? 2 : grade == GRADE_EASY ? 5 : 3;
        else if (prev == 2) next = grade == GRADE_VAGUE ? 3 : grade == GRADE_EASY ? 6 : 4;
        else {
            double mult = grade == GRADE_VAGUE ? Math.max(1.2, e.ease - 0.6)
                : grade == GRADE_EASY ? e.ease + 0.4 : e.ease;
            next = (int) Math.round(prev * mult);
        }
        e.intervalDays = Math.max(1, Math.min(180, next));
        e.dueMs = nowMs + e.intervalDays * DAY_MS;
        return e.dueMs;
    }

    /** Preview label for a grade button, e.g. "10分钟后" / "4天后". */
    public static String srsPreviewLabel(VocabEntry e, int grade) {
        VocabEntry copy = copyEntry(e);
        long due = srsReview(copy, grade, 0);
        if (due < DAY_MS) return "10分钟后";
        return (due / DAY_MS) + "天后";
    }

    public static VocabEntry copyEntry(VocabEntry e) {
        VocabEntry c = new VocabEntry();
        c.word = e.word; c.addedMs = e.addedMs;
        c.sourceItemId = e.sourceItemId; c.sourceTitle = e.sourceTitle;
        c.sentence = e.sentence; c.sentenceZh = e.sentenceZh;
        c.cueStartMs = e.cueStartMs;
        c.phoneticUk = e.phoneticUk; c.phoneticUs = e.phoneticUs; c.pos = e.pos;
        c.meaning = e.meaning; c.contextMeaning = e.contextMeaning;
        c.collocations.addAll(e.collocations);
        c.exampleEn = e.exampleEn; c.exampleZh = e.exampleZh;
        c.roots = e.roots; c.mnemonic = e.mnemonic;
        c.synonyms = e.synonyms; c.antonyms = e.antonyms;
        c.forms = e.forms; c.imageKeyword = e.imageKeyword;
        c.reps = e.reps; c.lapses = e.lapses;
        c.correct = e.correct; c.wrong = e.wrong;
        c.ease = e.ease; c.intervalDays = e.intervalDays;
        c.dueMs = e.dueMs; c.lastReviewMs = e.lastReviewMs;
        return c;
    }

    /** 0..100 mastery from interval length + accuracy. */
    public static int masteryPercent(VocabEntry e) {
        if (e.reps == 0 && e.correct == 0) return 0;
        int byInterval = e.intervalDays >= 60 ? 100
            : e.intervalDays >= 30 ? 88 : e.intervalDays >= 15 ? 74
            : e.intervalDays >= 7 ? 60 : e.intervalDays >= 4 ? 46
            : e.intervalDays >= 2 ? 34 : e.intervalDays >= 1 ? 24 : 12;
        int total = e.correct + e.wrong;
        if (total > 0) {
            int acc = e.correct * 100 / total;
            byInterval = (byInterval * 3 + acc) / 4;
        }
        return Math.max(0, Math.min(100, byInterval));
    }
    public static boolean isMastered(VocabEntry e) {
        return e.intervalDays >= 30 && masteryPercent(e) >= 80;
    }
    public static String stageLabel(VocabEntry e) {
        if (isMastered(e)) return "已掌握";
        if (e.reps == 0 && e.correct == 0 && e.wrong == 0) return "新词";
        if (e.intervalDays >= 15) return "巩固中";
        if (e.intervalDays >= 4) return "熟悉中";
        return "学习中";
    }

    /** Due entries (dueMs <= now), most overdue first, then newest. */
    public static List<VocabEntry> dueQueue(List<VocabEntry> all, long nowMs) {
        List<VocabEntry> out = new ArrayList<>();
        for (VocabEntry e : all) if (e.dueMs <= nowMs) out.add(e);
        java.util.Collections.sort(out, (a, b) -> {
            int c = Long.compare(a.dueMs, b.dueMs);
            return c != 0 ? c : Long.compare(b.addedMs, a.addedMs);
        });
        return out;
    }
    public static int dueCount(List<VocabEntry> all, long nowMs) {
        int n = 0;
        for (VocabEntry e : all) if (e.dueMs <= nowMs) n++;
        return n;
    }
    public static int masteredCount(List<VocabEntry> all) {
        int n = 0;
        for (VocabEntry e : all) if (isMastered(e)) n++;
        return n;
    }
    /** Next future due time, or -1 when nothing is scheduled ahead. */
    public static long nextDueMs(List<VocabEntry> all, long nowMs) {
        long best = -1;
        for (VocabEntry e : all)
            if (e.dueMs > nowMs && (best < 0 || e.dueMs < best)) best = e.dueMs;
        return best;
    }
    /** Human due label: 今天到期 / 明天复习 / 3天后复习 / 已逾期2天. */
    public static String dueLabel(VocabEntry e, long nowMs) {
        if (e.dueMs <= 0) return "待学习";
        long diff = e.dueMs - nowMs;
        if (diff <= 0) {
            long over = -diff / DAY_MS;
            return over >= 1 ? "已逾期" + over + "天" : "今天到期";
        }
        long days = (diff + DAY_MS - 1) / DAY_MS;
        if (days <= 1) return "明天复习";
        return days + "天后复习";
    }

    /** Legacy bare words -> entries due now (keeps old tallies via caller). */
    public static List<VocabEntry> migrateLegacyVocab(List<String> words, long nowMs) {
        List<VocabEntry> out = new ArrayList<>();
        if (words == null) return out;
        for (String w : words) {
            if (w == null || w.trim().isEmpty()) continue;
            VocabEntry e = new VocabEntry();
            e.word = w.trim().toLowerCase(java.util.Locale.US);
            e.addedMs = nowMs;
            e.dueMs = nowMs;
            out.add(e);
        }
        return out;
    }

    public static String vocabToJson(List<VocabEntry> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            VocabEntry e = list.get(i);
            if (i > 0) sb.append(',');
            sb.append('{')
              .append("\"word\":").append(jsonStr(e.word))
              .append(",\"addedMs\":").append(e.addedMs)
              .append(",\"sourceItemId\":").append(jsonStr(e.sourceItemId))
              .append(",\"sourceTitle\":").append(jsonStr(e.sourceTitle))
              .append(",\"sentence\":").append(jsonStr(e.sentence))
              .append(",\"sentenceZh\":").append(jsonStr(e.sentenceZh))
              .append(",\"cueStartMs\":").append(e.cueStartMs)
              .append(",\"phoneticUk\":").append(jsonStr(e.phoneticUk))
              .append(",\"phoneticUs\":").append(jsonStr(e.phoneticUs))
              .append(",\"pos\":").append(jsonStr(e.pos))
              .append(",\"meaning\":").append(jsonStr(e.meaning))
              .append(",\"contextMeaning\":").append(jsonStr(e.contextMeaning))
              .append(",\"collocations\":").append(jsonStr(joinList(e.collocations, "\u0001")))
              .append(",\"exampleEn\":").append(jsonStr(e.exampleEn))
              .append(",\"exampleZh\":").append(jsonStr(e.exampleZh))
              .append(",\"roots\":").append(jsonStr(e.roots))
              .append(",\"mnemonic\":").append(jsonStr(e.mnemonic))
              .append(",\"synonyms\":").append(jsonStr(e.synonyms))
              .append(",\"antonyms\":").append(jsonStr(e.antonyms))
              .append(",\"forms\":").append(jsonStr(e.forms))
              .append(",\"imageKeyword\":").append(jsonStr(e.imageKeyword))
              .append(",\"reps\":").append(e.reps)
              .append(",\"lapses\":").append(e.lapses)
              .append(",\"correct\":").append(e.correct)
              .append(",\"wrong\":").append(e.wrong)
              .append(",\"ease\":").append(e.ease)
              .append(",\"intervalDays\":").append(e.intervalDays)
              .append(",\"dueMs\":").append(e.dueMs)
              .append(",\"lastReviewMs\":").append(e.lastReviewMs)
              .append('}');
        }
        return sb.append(']').toString();
    }
    private static String joinList(List<String> list, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(list.get(i));
        }
        return sb.toString();
    }
    public static List<VocabEntry> vocabFromJson(String json) {
        List<VocabEntry> out = new ArrayList<>();
        if (json == null || json.trim().isEmpty()) return out;
        try {
            for (Object o : asList(parseJson(json))) {
                Map<String, Object> m = asMap(o);
                VocabEntry e = new VocabEntry();
                e.word = asStr(m.get("word"));
                if (e.word.isEmpty()) continue;
                e.addedMs = (long) asNum(m.get("addedMs"));
                e.sourceItemId = asStr(m.get("sourceItemId"));
                e.sourceTitle = asStr(m.get("sourceTitle"));
                e.sentence = asStr(m.get("sentence"));
                e.sentenceZh = asStr(m.get("sentenceZh"));
                e.cueStartMs = m.containsKey("cueStartMs")
                    ? (long) asNum(m.get("cueStartMs")) : -1;
                e.phoneticUk = asStr(m.get("phoneticUk"));
                e.phoneticUs = asStr(m.get("phoneticUs"));
                e.pos = asStr(m.get("pos"));
                e.meaning = asStr(m.get("meaning"));
                e.contextMeaning = asStr(m.get("contextMeaning"));
                String col = asStr(m.get("collocations"));
                if (!col.isEmpty())
                    for (String c : col.split("\u0001"))
                        if (!c.trim().isEmpty()) e.collocations.add(c.trim());
                e.exampleEn = asStr(m.get("exampleEn"));
                e.exampleZh = asStr(m.get("exampleZh"));
                e.roots = asStr(m.get("roots"));
                e.mnemonic = asStr(m.get("mnemonic"));
                e.synonyms = asStr(m.get("synonyms"));
                e.antonyms = asStr(m.get("antonyms"));
                e.forms = asStr(m.get("forms"));
                e.imageKeyword = asStr(m.get("imageKeyword"));
                e.reps = (int) asNum(m.get("reps"));
                e.lapses = (int) asNum(m.get("lapses"));
                e.correct = (int) asNum(m.get("correct"));
                e.wrong = (int) asNum(m.get("wrong"));
                e.ease = m.containsKey("ease") ? asNum(m.get("ease")) : 2.5;
                if (e.ease < 1.3) e.ease = 1.3;
                e.intervalDays = (int) asNum(m.get("intervalDays"));
                e.dueMs = (long) asNum(m.get("dueMs"));
                e.lastReviewMs = (long) asNum(m.get("lastReviewMs"));
                out.add(e);
            }
        } catch (Exception ignored) {}
        return out;
    }

    /** Extended panorama prompt: v0.22 fields + roots/mnemonic/syn/ant/forms. */
    public static String wordDetailSystem() {
        return "你是英语老师，为生词制作一张全景单词卡。严格按下面字段逐行输出，"
            + "每行一个字段，不要加标题、不要用 Markdown、不要多余解释；"
            + "释义和讲解必须用中文：\n"
            + "英音：/音标/\n美音：/音标/\n词性：n.（只写词性缩写）\n"
            + "释义：核心中文释义（简短，多个义项用；分隔）\n"
            + "本句释义：结合所给句子语境一句话说明这个词在这里的意思（中文；没给句子就写最常见用法）\n"
            + "词根词缀：拆解词根/前缀/后缀并说明各自含义（没有明显词根就写构词来源，一句话）\n"
            + "记忆法：一句有趣的联想记忆法（中文，可谐音或画面联想）\n"
            + "常见搭配：搭配1（中文意思）；搭配2（中文意思）；搭配3（中文意思）\n"
            + "同义词：词1（中文）；词2（中文）（没有就写 无）\n"
            + "反义词：词1（中文）（没有就写 无）\n"
            + "词形变化：如 复数/过去式/比较级/派生词，写主要形式（没有就写 无）\n"
            + "例句：一个简短英文例句\n例句翻译：例句的中文翻译\n"
            + "图片关键词：1-3个英文单词，描述最能代表该词义的具体画面（用于配图搜索）";
    }
    /** Copy parsed panorama fields into an entry (non-empty wins). */
    public static void applyWordCard(VocabEntry e, WordCard w) {
        if (e == null || w == null) return;
        if (!w.phoneticUk.isEmpty()) e.phoneticUk = w.phoneticUk;
        if (!w.phoneticUs.isEmpty()) e.phoneticUs = w.phoneticUs;
        if (!w.pos.isEmpty()) e.pos = w.pos;
        if (!w.meaning.isEmpty()) e.meaning = w.meaning;
        if (!w.contextMeaning.isEmpty()) e.contextMeaning = w.contextMeaning;
        if (!w.collocations.isEmpty()) {
            e.collocations.clear();
            e.collocations.addAll(w.collocations);
        }
        if (!w.exampleEn.isEmpty()) e.exampleEn = w.exampleEn;
        if (!w.exampleZh.isEmpty()) e.exampleZh = w.exampleZh;
        if (!w.roots.isEmpty()) e.roots = w.roots;
        if (!w.mnemonic.isEmpty()) e.mnemonic = w.mnemonic;
        if (!w.synonyms.isEmpty() && !"无".equals(w.synonyms)) e.synonyms = w.synonyms;
        if (!w.antonyms.isEmpty() && !"无".equals(w.antonyms)) e.antonyms = w.antonyms;
        if (!w.forms.isEmpty() && !"无".equals(w.forms)) e.forms = w.forms;
        if (!w.imageKeyword.isEmpty()) e.imageKeyword = w.imageKeyword;
    }

    // ---------- v0.25: practice question generation ----------
    public static final class ChoiceQuestion {
        public String prompt = "";       // what is shown
        public String promptSub = "";    // hint line
        public final List<String> options = new ArrayList<>();
        public int correctIndex = 0;
    }
    private static final String[] FALLBACK_MEANINGS = {
        "放弃；抛弃", "能力；才能", "接受；收到", "到达；抵达", "相信；信任",
        "选择；挑选", "决定；下决心", "描述；形容", "享受；喜欢", "解释；说明",
        "发生；出现", "重要；要紧的", "旅行；行程", "知识；学问", "语言；言语",
        "记忆；回忆", "自然；大自然", "机会；时机", "练习；训练", "问题；疑问",
    };
    private static final String[] FALLBACK_WORDS = {
        "abandon", "ability", "accept", "arrive", "believe", "choose", "decide",
        "describe", "enjoy", "explain", "happen", "important", "journey",
        "knowledge", "language", "memory", "nature", "opportunity",
        "practice", "question",
    };
    /**
     * Build a 4-option question. mode 0 = 看词选义, 1 = 看义选词.
     * Distractors come from other saved words first, then a built-in pool,
     * so it works with as few as one saved word. Deterministic per seed.
     */
    public static ChoiceQuestion buildChoice(VocabEntry target,
            List<VocabEntry> pool, int mode, long seed) {
        ChoiceQuestion q = new ChoiceQuestion();
        java.util.Random rnd = new java.util.Random(seed);
        String correct = mode == 1 ? target.word
            : (target.meaning.isEmpty() ? target.word : firstMeaning(target.meaning));
        q.prompt = mode == 1
            ? (target.meaning.isEmpty() ? "（释义待生成）" : firstMeaning(target.meaning))
            : target.word;
        q.promptSub = mode == 1 ? "选出对应的英文单词"
            : (target.phoneticUs.isEmpty() ? "选出正确释义"
                : "美 " + target.phoneticUs + " · 选出正确释义");
        List<String> distractors = new ArrayList<>();
        if (pool != null) {
            List<VocabEntry> shuffled = new ArrayList<>(pool);
            java.util.Collections.shuffle(shuffled, rnd);
            for (VocabEntry e : shuffled) {
                if (e.word.equalsIgnoreCase(target.word)) continue;
                String cand = mode == 1 ? e.word
                    : (e.meaning.isEmpty() ? "" : firstMeaning(e.meaning));
                if (!cand.isEmpty() && !cand.equals(correct)
                        && !distractors.contains(cand))
                    distractors.add(cand);
                if (distractors.size() >= 3) break;
            }
        }
        String[] fallback = mode == 1 ? FALLBACK_WORDS : FALLBACK_MEANINGS;
        int guard = 0;
        while (distractors.size() < 3 && guard++ < 60) {
            String cand = fallback[rnd.nextInt(fallback.length)];
            if (!cand.equals(correct) && !distractors.contains(cand))
                distractors.add(cand);
        }
        q.options.add(correct);
        q.options.addAll(distractors.subList(0, Math.min(3, distractors.size())));
        java.util.Collections.shuffle(q.options, rnd);
        q.correctIndex = q.options.indexOf(correct);
        return q;
    }
    public static String firstMeaning(String meaning) {
        if (meaning == null) return "";
        String m = meaning.trim();
        int cut = m.length();
        for (char sep : new char[]{'；', ';', '，', ','}) {
            int i = m.indexOf(sep);
            if (i > 0 && i < cut) cut = i;
        }
        return m.substring(0, cut).trim();
    }
    /** Spelling check: case/space-insensitive exact match. */
    public static boolean checkSpelling(String input, String word) {
        if (input == null || word == null) return false;
        return input.trim().equalsIgnoreCase(word.trim());
    }
    /** Letter hint like s_a_h_t_i (every other letter shown). */
    public static String spellingHint(String word) {
        if (word == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < word.length(); i++) {
            if (i > 0) sb.append(' ');
            char c = word.charAt(i);
            sb.append(i % 2 == 0 ? c : '_');
        }
        return sb.toString();
    }
    /**
     * Cloze: blank the target word (or a simple inflected form) out of its
     * source sentence. Returns "" when the word is not found.
     */
    public static String makeCloze(String sentence, String word) {
        if (sentence == null || word == null || word.isEmpty()) return "";
        Pattern p = Pattern.compile("(?i)\\b" + Pattern.quote(word)
            + "(s|es|ed|ing|d)?\\b");
        Matcher m = p.matcher(sentence);
        if (!m.find()) return "";
        return sentence.substring(0, m.start()) + "______"
            + sentence.substring(m.end());
    }


    // ---------- v0.30: offline translation (OPUS-MT en->zh, local) ----------
    // Xenova/opus-mt-en-zh quantized ONNX (MarianMT, Helsinki-NLP OPUS-MT),
    // downloaded in-app (~119MB total, not in the APK), run through a small
    // JNI bridge (jni/opus_mt_jni.c) on the bundled ONNX Runtime core.
    // Greedy decoding, sentence by sentence: translations are one-to-one
    // with cues by construction and can never shift like batch replies.
    public static final String TRANSLATE_SOURCE_CLOUD = "cloud";
    public static final String TRANSLATE_SOURCE_OFFLINE = "offline";
    // v0.44: system translation / built-in AI sources removed (uc:
    // phone-model translation quality was poor); stored values for
    // those sources fall back to offline translation.
    /** Unknown -> cloud; removed phone sources -> offline. */
    public static String normalizeTranslateSource(String v) {
        if (TRANSLATE_SOURCE_OFFLINE.equals(v)
                || "system".equals(v) || "builtin_ai".equals(v))
            return TRANSLATE_SOURCE_OFFLINE;
        return TRANSLATE_SOURCE_CLOUD;
    }
    // ---------- v0.44: title translation ----------
    /** Title worth translating: has Latin letters and no cached zh yet. */
    public static boolean needsTitleTranslation(String title, String titleZh) {
        if (titleZh != null && !titleZh.trim().isEmpty()) return false;
        return titleHasLatin(title);
    }
    public static boolean titleHasLatin(String title) {
        if (title == null) return false;
        int latin = 0, cjk = 0;
        for (char c : title.toCharArray()) {
            if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z')) latin++;
            else if (c >= 0x4E00 && c <= 0x9FFF) cjk++;
        }
        return latin >= 3 && latin > cjk;
    }
    /** Clean a title translation reply: first line, no quotes/labels. */
    public static String cleanTitleTranslation(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        int nl = t.indexOf('\n');
        if (nl >= 0) t = t.substring(0, nl).trim();
        t = t.replaceAll("^(译文|翻译|中文标题)[:：]\\s*", "");
        if (t.length() >= 2 && ((t.startsWith("\u201c") && t.endsWith("\u201d"))
                || (t.startsWith("\"") && t.endsWith("\""))
                || (t.startsWith("《") && t.endsWith("》"))))
            t = t.substring(1, t.length() - 1).trim();
        return t;
    }
    /** Accept only if it actually contains Chinese and differs. */
    public static boolean titleTranslationOk(String title, String zh) {
        if (zh == null || zh.trim().isEmpty()) return false;
        if (zh.trim().equals(title == null ? "" : title.trim())) return false;
        for (char c : zh.toCharArray())
            if (c >= 0x4E00 && c <= 0x9FFF) return true;
        return false;
    }

    // ---------- v0.43: Hy-MT offline translation (llama.cpp) ----------
    // Tencent Hy-MT1.5-1.8B-1.25bit GGUF (STQ1_0, ~440MB), downloaded
    // in-app, run via llama.cpp (PR #22836 STQ kernel) in ":offline".
    // Snapdragon 8 Elite Gen 5 has SME but not SME2, so the 1.25bit
    // build (not the 2bit SME2 one) is the right variant for uc's phone.
    public static final String OFFLINE_ENGINE_HYMT = "hymt";
    public static final String OFFLINE_ENGINE_OPUS = "opus";
    public static String normalizeOfflineEngine(String v) {
        return OFFLINE_ENGINE_OPUS.equals(v)
            ? OFFLINE_ENGINE_OPUS : OFFLINE_ENGINE_HYMT;
    }
    /**
     * Engine actually used for offline translation: the user's pick when
     * its model is downloaded; if they picked Hy-MT (new default) but
     * only OPUS-MT is on disk, keep using OPUS-MT instead of blocking
     * (upgrade must not break working offline translation), and vice
     * versa. Returns "" when neither model is ready.
     */
    public static String effectiveOfflineEngine(String pref,
            boolean hymtReady, boolean opusReady) {
        String want = normalizeOfflineEngine(pref);
        if (OFFLINE_ENGINE_HYMT.equals(want))
            return hymtReady ? OFFLINE_ENGINE_HYMT
                : opusReady ? OFFLINE_ENGINE_OPUS : "";
        return opusReady ? OFFLINE_ENGINE_OPUS
            : hymtReady ? OFFLINE_ENGINE_HYMT : "";
    }
    public static final String HYMT_MODEL_FILE = "Hy-MT1.5-1.8B-1.25bit.gguf";
    public static final long HYMT_MODEL_BYTES = 461860704L;
    public static final String HYMT_MODEL_SHA256 =
        "93e025c93cc082e73a3f142b757623a8b9cf541c020a8013ca4ee669556860ab";
    private static final String HYMT_REPO =
        "AngelSlim/Hy-MT1.5-1.8B-1.25bit-GGUF/resolve/main/";
    public static String[] hymtDownloadUrls() {
        return new String[]{
            "https://hf-mirror.com/" + HYMT_REPO + HYMT_MODEL_FILE,
            "https://huggingface.co/" + HYMT_REPO + HYMT_MODEL_FILE};
    }
    public static boolean hymtSha256Ok(String actualHex) {
        return actualHex != null
            && HYMT_MODEL_SHA256.equalsIgnoreCase(actualHex.trim());
    }
    /** ready / corrupt / partial / missing from on-disk sizes. */
    public static String hymtModelState(long modelBytes, long partBytes) {
        if (modelBytes == HYMT_MODEL_BYTES) return "ready";
        if (modelBytes > 0) return "corrupt";
        if (partBytes > 0) return "partial";
        return "missing";
    }
    /**
     * Hy-MT chat prompt for one cue. The GGUF carries Tencent's chat
     * template with special tokens; we render it directly and tokenize
     * with parse_special so the markers become single special ids.
     * Previous cue is passed as reference context only (helps pronouns /
     * names) with an explicit instruction to translate just the segment.
     */
    public static String hymtPrompt(String text, String prevText) {
        String t = text == null ? "" : text.trim();
        String prev = prevText == null ? "" : prevText.trim();
        StringBuilder sb = new StringBuilder();
        sb.append("<\uFF5Fhy_begin\u2581of\u2581sentence\uFF5F>")
          .append("<\uFF5Fhy_User\uFF5F>");
        if (!prev.isEmpty() && !prev.equals(t)) {
            sb.append("Translate the following segment into Chinese, "
                + "without additional explanation. The previous segment "
                + "is only context for reference; translate only the "
                + "segment after \"Segment:\".\nContext: ")
              .append(prev).append("\nSegment: ").append(t);
        } else {
            sb.append("Translate the following segment into Chinese, "
                + "without additional explanation. ").append(t);
        }
        sb.append("<\uFF5Fhy_Assistant\uFF5F>");
        return sb.toString();
    }
    /** Strip special-token echoes / wrapping quotes from Hy-MT output. */
    public static String cleanHymtOutput(String raw) {
        if (raw == null) return "";
        String s = raw.replaceAll("<[^>]{0,40}>", " ")
            .replace("\uFF5F", " ").trim();
        // drop a leading label the model sometimes adds
        s = s.replaceFirst("^(译文|翻译|中文)[:：]\\s*", "");
        if (s.length() >= 2
                && ((s.startsWith("\u201C") && s.endsWith("\u201D"))
                    || (s.startsWith("\"") && s.endsWith("\""))))
            s = s.substring(1, s.length() - 1).trim();
        return s.replaceAll("\\s+", " ").trim();
    }

    public static final String MT_ENCODER_FILE = "encoder_model_quantized.onnx";
    public static final String MT_DECODER_FILE = "decoder_model_quantized.onnx";
    public static final String MT_TOKENIZER_FILE = "tokenizer.json";
    public static final long MT_ENCODER_BYTES = 52899742L;
    public static final long MT_DECODER_BYTES = 59842102L;
    public static final long MT_TOKENIZER_BYTES = 6380952L;
    public static final long MT_TOTAL_BYTES =
        MT_ENCODER_BYTES + MT_DECODER_BYTES + MT_TOKENIZER_BYTES;
    public static final String MT_ENCODER_SHA256 =
        "d3b7912bf6a9bd27e4c074c2df91d4ff3d5b4bc5f7f6c8d7cc9c805c98fbafee";
    public static final String MT_DECODER_SHA256 =
        "2c66a3981099b40edbb3a0d65e015d05964d42fecb9780f8422776eff5939112";
    public static final String MT_TOKENIZER_SHA256 =
        "d0c7da27056e8f42adce9e76d8e792e5daa64e15f5acd2e7aabf0121877dd4c1";
    public static final int MT_EOS_ID = 0;
    public static final int MT_UNK_ID = 1;
    public static final int MT_PAD_ID = 65000;
    private static final String MT_REPO = "Xenova/opus-mt-en-zh/resolve/main/";

    /** Download sources for an MT model file: hf-mirror first, huggingface fallback. */
    public static String[] mtDownloadUrls(String fileName) {
        String path = MT_TOKENIZER_FILE.equals(fileName) ? fileName : "onnx/" + fileName;
        return new String[]{
            "https://hf-mirror.com/" + MT_REPO + path,
            "https://huggingface.co/" + MT_REPO + path};
    }
    public static long mtExpectedBytes(String fileName) {
        if (MT_ENCODER_FILE.equals(fileName)) return MT_ENCODER_BYTES;
        if (MT_DECODER_FILE.equals(fileName)) return MT_DECODER_BYTES;
        return MT_TOKENIZER_BYTES;
    }
    public static String mtExpectedSha256(String fileName) {
        if (MT_ENCODER_FILE.equals(fileName)) return MT_ENCODER_SHA256;
        if (MT_DECODER_FILE.equals(fileName)) return MT_DECODER_SHA256;
        return MT_TOKENIZER_SHA256;
    }
    public static boolean mtSha256Ok(String actualHex, String fileName) {
        return actualHex != null
            && mtExpectedSha256(fileName).equalsIgnoreCase(actualHex.trim());
    }
    /** ready / corrupt / partial / missing from on-disk sizes (0 = absent). */
    public static String mtModelState(long encBytes, long decBytes, long tokBytes,
                                      long partBytes) {
        boolean encOk = encBytes == MT_ENCODER_BYTES;
        boolean decOk = decBytes == MT_DECODER_BYTES;
        boolean tokOk = tokBytes == MT_TOKENIZER_BYTES;
        if (encOk && decOk && tokOk) return "ready";
        if ((encBytes > 0 && !encOk) || (decBytes > 0 && !decOk)
                || (tokBytes > 0 && !tokOk)) return "corrupt";
        if (partBytes > 0 || encBytes > 0 || decBytes > 0 || tokBytes > 0)
            return "partial";
        return "missing";
    }

    /**
     * SentencePiece-unigram tokenizer for OPUS-MT, parsed from the model's
     * tokenizer.json ("model":{"vocab":[[piece,score],...]}; index = id).
     * Pure Java so it is unit-testable off-device; encoding is Viterbi over
     * the metaspace-prefixed text, exactly as validated locally against
     * onnxruntime before integration.
     */
    public static final class MtTokenizer {
        private final String[] pieces;
        private final double[] scores;
        private final java.util.Map<String, Integer> pieceToId;
        private final int maxPieceLen;

        public MtTokenizer(String tokenizerJson) {
            int at = tokenizerJson.indexOf("\"vocab\"");
            if (at < 0) throw new IllegalArgumentException("tokenizer.json 无 vocab");
            int open = tokenizerJson.indexOf('[', at);
            java.util.List<String> ps = new java.util.ArrayList<>();
            java.util.List<Double> ss = new java.util.ArrayList<>();
            int i = open + 1;
            int n = tokenizerJson.length();
            while (i < n) {
                while (i < n && (tokenizerJson.charAt(i) == ' '
                        || tokenizerJson.charAt(i) == ',' || tokenizerJson.charAt(i) == '\n'
                        || tokenizerJson.charAt(i) == '\r' || tokenizerJson.charAt(i) == '\t')) i++;
                if (i >= n || tokenizerJson.charAt(i) == ']') break;
                if (tokenizerJson.charAt(i) != '[') break;
                i++; // [
                while (i < n && " \n\r\t".indexOf(tokenizerJson.charAt(i)) >= 0) i++;
                if (i >= n || tokenizerJson.charAt(i) != '"') break;
                StringBuilder piece = new StringBuilder();
                i++; // opening quote
                while (i < n && tokenizerJson.charAt(i) != '"') {
                    char c = tokenizerJson.charAt(i);
                    if (c == '\\' && i + 1 < n) {
                        char e = tokenizerJson.charAt(i + 1);
                        if (e == 'u' && i + 5 < n) {
                            piece.append((char) Integer.parseInt(
                                tokenizerJson.substring(i + 2, i + 6), 16));
                            i += 6;
                        } else {
                            piece.append(e == 'n' ? '\n' : e == 't' ? '\t'
                                : e == 'r' ? '\r' : e);
                            i += 2;
                        }
                    } else {
                        piece.append(c);
                        i++;
                    }
                }
                i++; // closing quote
                while (i < n && tokenizerJson.charAt(i) != ','
                        && tokenizerJson.charAt(i) != ']') i++;
                double score = 0;
                if (i < n && tokenizerJson.charAt(i) == ',') {
                    int start = ++i;
                    while (i < n && tokenizerJson.charAt(i) != ']') i++;
                    try {
                        score = Double.parseDouble(
                            tokenizerJson.substring(start, i).trim());
                    } catch (NumberFormatException ignored) {}
                }
                while (i < n && tokenizerJson.charAt(i) != ']') i++;
                i++; // ]
                ps.add(piece.toString());
                ss.add(score);
            }
            if (ps.size() < 1000)
                throw new IllegalArgumentException("tokenizer vocab 太小：" + ps.size());
            pieces = ps.toArray(new String[0]);
            scores = new double[ss.size()];
            pieceToId = new java.util.HashMap<>(pieces.length * 2);
            int max = 1;
            for (int k = 0; k < pieces.length; k++) {
                scores[k] = ss.get(k);
                if (!pieceToId.containsKey(pieces[k])) pieceToId.put(pieces[k], k);
                if (pieces[k].length() > max) max = pieces[k].length();
            }
            maxPieceLen = max;
        }

        public int vocabSize() { return pieces.length; }

        /** Encode English text to ids with trailing EOS (Marian convention). */
        public int[] encode(String text) {
            String t = text == null ? "" : text.trim().replaceAll("\\s+", " ");
            if (t.isEmpty()) return new int[]{MT_EOS_ID};
            String s = "\u2581" + t.replace(" ", "\u2581");
            int n = s.length();
            double[] best = new double[n + 1];
            int[] backPos = new int[n + 1];
            int[] backId = new int[n + 1];
            java.util.Arrays.fill(best, -1e18);
            best[0] = 0;
            for (int i = 0; i < n; i++) {
                if (best[i] <= -1e17) continue;
                int upTo = Math.min(n, i + maxPieceLen);
                for (int j = i + 1; j <= upTo; j++) {
                    Integer id = pieceToId.get(s.substring(i, j));
                    if (id == null) continue;
                    double sc = best[i] + scores[id];
                    if (sc > best[j]) { best[j] = sc; backPos[j] = i; backId[j] = id; }
                }
                // unknown single char -> <unk> with a heavy penalty
                if (best[i] - 20 > best[i + 1]) {
                    best[i + 1] = best[i] - 20;
                    backPos[i + 1] = i;
                    backId[i + 1] = MT_UNK_ID;
                }
            }
            java.util.List<Integer> ids = new java.util.ArrayList<>();
            for (int j = n; j > 0; j = backPos[j]) ids.add(backId[j]);
            int[] out = new int[ids.size() + 1];
            for (int k = 0; k < ids.size(); k++) out[k] = ids.get(ids.size() - 1 - k);
            out[ids.size()] = MT_EOS_ID;
            return out;
        }

        /** Decode target ids to Chinese text with light punctuation cleanup. */
        public String decode(int[] ids) {
            StringBuilder sb = new StringBuilder();
            if (ids != null) {
                for (int id : ids) {
                    if (id == MT_EOS_ID || id == MT_PAD_ID) continue;
                    if (id >= 0 && id < pieces.length) sb.append(pieces[id]);
                }
            }
            return cleanMtOutput(sb.toString().replace('\u2581', ' '));
        }
    }

    /** OPUS-MT emits ASCII punctuation/spaces; normalize for Chinese display. */
    public static String cleanMtOutput(String raw) {
        if (raw == null) return "";
        String s = raw.trim().replaceAll("\\s+", " ");
        s = s.replace(" ,", ",").replace(" .", ".").replace(" ?", "?")
             .replace(" !", "!").replace(" ;", ";").replace(" :", ":");
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' && i > 0 && i + 1 < s.length()
                    && isCjk(s.charAt(i - 1)) && isCjk(s.charAt(i + 1))) continue;
            sb.append(c);
        }
        s = sb.toString();
        // ASCII punctuation after CJK -> full-width, matching cloud output
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            boolean afterCjk = i > 0 && isCjk(s.charAt(i - 1));
            if (afterCjk && c == ',') out.append('\uFF0C');
            else if (afterCjk && c == '.') out.append('\u3002');
            else if (afterCjk && c == '?') out.append('\uFF1F');
            else if (afterCjk && c == '!') out.append('\uFF01');
            else if (afterCjk && c == ';') out.append('\uFF1B');
            else if (afterCjk && c == ':') out.append('\uFF1A');
            else out.append(c);
        }
        return out.toString().trim();
    }

    private static boolean isCjk(char c) {
        return c >= '\u4E00' && c <= '\u9FFF';
    }

    /** Max target tokens for a source sentence (runaway guard). */
    public static int mtMaxTargetLen(int srcTokens) {
        return Math.max(16, Math.min(160, srcTokens * 2 + 12));
    }


    /** One-line escaping for the MT job input/result files (one cue per line). */
    public static String mtEscapeLine(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r");
    }
    public static String mtUnescapeLine(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                char e = s.charAt(++i);
                sb.append(e == 'n' ? '\n' : e == 'r' ? '\r' : e);
            } else sb.append(c);
        }
        return sb.toString();
    }

    // ---------- v0.31: embedded cover art ----------
    /** Cached cover thumbnails are stored ~this many px on the long side. */
    public static final int COVER_TARGET_PX = 200;
    /** First Range window fetched from a cloud file head to find cover art. */
    public static final int COVER_HEAD_BYTES = 256 * 1024;
    /** Hard cap on head bytes fetched for one cloud cover (traffic guard). */
    public static final int COVER_HEAD_MAX_BYTES = 1536 * 1024;
    /** A failed / no-cover cloud lookup is not retried for this long. */
    public static final long COVER_RETRY_MS = 3L * 24 * 3600 * 1000;

    /**
     * Stable on-disk cache key for an item's cover. Includes the source
     * identity (local path / cloud fs_id) and size, so a re-downloaded or
     * replaced file gets a fresh key instead of a stale cover / stale
     * "no cover" marker.
     */
    public static String coverCacheKey(String id, long cloudFsId, String path, long size) {
        String src = (id == null ? "" : id) + "|" + cloudFsId + "|"
            + (path == null ? "" : path) + "|" + size;
        long h1 = 0xcbf29ce484222325L, h2 = 0x84222325cbf29ce4L;
        for (int i = 0; i < src.length(); i++) {
            char c = src.charAt(i);
            h1 = (h1 ^ c) * 0x100000001b3L;
            h2 = (h2 ^ (c * 31L + i)) * 0x100000001b3L;
        }
        return String.format("%016x%016x", h1, h2);
    }

    /** Where a cover can come from: "local" file, "cloud" lookup, or "none". */
    public static String coverPlan(boolean localExists, boolean isCloud, long cloudFsId) {
        if (localExists) return "local";
        if (isCloud && cloudFsId > 0) return "cloud";
        return "none";
    }

    // v0.33: manual cover refresh outcomes (distinguish "file really has
    // no cover" from "fetch failed, retry later" so refresh can tell the
    // user which one happened instead of silently keeping the letter).
    public static final int COVER_OK = 1;
    public static final int COVER_NONE = 0;
    public static final int COVER_FAILED = -1;

    /** Sample item has no source file; everything else can refresh. */
    public static boolean canRefreshCover(String id, boolean localExists,
            boolean isCloud, long cloudFsId) {
        if (id == null || "sample".equals(id)) return false;
        return localExists || (isCloud && cloudFsId > 0);
    }

    /**
     * Head window for a cloud cover fetch: first try the small window,
     * then the declared ID3 tag size, finally (manual refresh only) the
     * traffic cap. Never exceeds COVER_HEAD_MAX_BYTES.
     */
    public static int coverHeadWindow(int attempt, int tagSize, boolean force) {
        if (attempt <= 0) return COVER_HEAD_BYTES;
        if (tagSize > COVER_HEAD_BYTES)
            return Math.min(tagSize, COVER_HEAD_MAX_BYTES);
        return force ? COVER_HEAD_MAX_BYTES : COVER_HEAD_BYTES;
    }

    /** Batch refresh summary line, e.g. for the completion toast. */
    public static String coverRefreshSummary(int ok, int none, int failed,
            boolean cancelled) {
        StringBuilder sb = new StringBuilder(cancelled ? "刷新封面已取消：" : "刷新封面完成：");
        sb.append("成功 ").append(ok).append(" 篇");
        if (none > 0) sb.append("，无内置封面 ").append(none).append(" 篇");
        if (failed > 0) sb.append("，获取失败 ").append(failed).append(" 篇（稍后再试）");
        return sb.toString();
    }

    /** Negative-cache gate: retry a failed cloud cover lookup after 3 days. */
    public static boolean coverRetryDue(long failedAtMs, long nowMs) {
        return failedAtMs <= 0 || nowMs - failedAtMs >= COVER_RETRY_MS;
    }

    /** Power-of-two decode sample so the long side lands near targetPx. */
    public static int coverSampleSize(int w, int h, int targetPx) {
        if (w <= 0 || h <= 0 || targetPx <= 0) return 1;
        int sample = 1;
        while (Math.max(w, h) / (sample * 2) >= targetPx) sample *= 2;
        return sample;
    }

    /** JPEG / PNG / WebP / GIF magic check for extracted cover bytes. */
    public static boolean isImageBytes(byte[] b) {
        if (b == null || b.length < 12) return false;
        if ((b[0] & 0xFF) == 0xFF && (b[1] & 0xFF) == 0xD8) return true; // JPEG
        if ((b[0] & 0xFF) == 0x89 && b[1] == 'P' && b[2] == 'N' && b[3] == 'G') return true;
        if (b[0] == 'G' && b[1] == 'I' && b[2] == 'F') return true;
        return b[0] == 'R' && b[1] == 'I' && b[2] == 'F' && b[3] == 'F'
            && b[8] == 'W' && b[9] == 'E' && b[10] == 'B' && b[11] == 'P';
    }

    /**
     * Best thumbnail URL from a Baidu filemetas / list body, or "".
     * Baidu returns thumbs {url1..url4} in increasing size; url3 is a good
     * cover size, fall back to whatever exists.
     */
    public static String parseBaiduThumb(String body) {
        Map<String, Object> root = asMap(parseJson(body == null ? "{}" : body));
        for (Object o : asList(root.get("list"))) {
            Map<String, Object> thumbs = asMap(asMap(o).get("thumbs"));
            for (String k : new String[]{"url3", "url2", "url4", "url1"}) {
                String u = asStr(thumbs.get(k));
                if (u.startsWith("http")) return u;
            }
        }
        return "";
    }

    /** Declared ID3v2 tag size (header+frames) from a file head, or 0. */
    public static int id3TagSize(byte[] head) {
        if (head == null || head.length < 10
                || head[0] != 'I' || head[1] != 'D' || head[2] != '3') return 0;
        int size = ((head[6] & 0x7F) << 21) | ((head[7] & 0x7F) << 14)
            | ((head[8] & 0x7F) << 7) | (head[9] & 0x7F);
        return 10 + size;
    }

    /**
     * Embedded picture from an ID3v2 head (mp3 APIC, v2.2 PIC), or null.
     * Works on a truncated head: returns the image only when the whole
     * APIC frame is inside the bytes given, so callers can fetch more of
     * the tag (see id3TagSize) and retry.
     */
    public static byte[] parseId3Cover(byte[] head) {
        if (head == null || head.length < 10
                || head[0] != 'I' || head[1] != 'D' || head[2] != '3') return null;
        int major = head[3] & 0xFF;
        int tagEnd = Math.min(head.length, id3TagSize(head));
        if (major == 2) { // v2.2: 3-char ids, 3-byte sizes, PIC frame
            int p = 10;
            while (p + 6 <= tagEnd) {
                String id = new String(head, p, 3, java.nio.charset.StandardCharsets.ISO_8859_1);
                int sz = ((head[p + 3] & 0xFF) << 16) | ((head[p + 4] & 0xFF) << 8)
                    | (head[p + 5] & 0xFF);
                if (sz <= 0 || p + 6 + sz > tagEnd) return null;
                if ("PIC".equals(id)) return apicImage(head, p + 6, sz, true);
                p += 6 + sz;
            }
            return null;
        }
        if (major != 3 && major != 4) return null;
        int p = 10;
        if ((head[5] & 0x40) != 0 && p + 4 <= tagEnd) { // extended header
            int ext = major == 4
                ? ((head[p] & 0x7F) << 21) | ((head[p + 1] & 0x7F) << 14)
                    | ((head[p + 2] & 0x7F) << 7) | (head[p + 3] & 0x7F)
                : ((head[p] & 0xFF) << 24) | ((head[p + 1] & 0xFF) << 16)
                    | ((head[p + 2] & 0xFF) << 8) | (head[p + 3] & 0xFF) + 4;
            p += Math.max(4, ext);
        }
        while (p + 10 <= tagEnd) {
            String id = new String(head, p, 4, java.nio.charset.StandardCharsets.ISO_8859_1);
            if (id.charAt(0) == 0) break; // padding
            int sz = major == 4
                ? ((head[p + 4] & 0x7F) << 21) | ((head[p + 5] & 0x7F) << 14)
                    | ((head[p + 6] & 0x7F) << 7) | (head[p + 7] & 0x7F)
                : ((head[p + 4] & 0xFF) << 24) | ((head[p + 5] & 0xFF) << 16)
                    | ((head[p + 6] & 0xFF) << 8) | (head[p + 7] & 0xFF);
            if (sz <= 0 || p + 10 + sz > tagEnd) return null;
            if ("APIC".equals(id)) return apicImage(head, p + 10, sz, false);
            p += 10 + sz;
        }
        return null;
    }

    /** APIC/PIC payload: encoding, mime/format, picture type, description, image. */
    private static byte[] apicImage(byte[] b, int off, int len, boolean v22) {
        int end = off + len;
        if (len < 4 || end > b.length) return null;
        int enc = b[off] & 0xFF;
        int p = off + 1;
        if (v22) {
            p += 3; // image format, e.g. JPG/PNG
        } else {
            while (p < end && b[p] != 0) p++; // MIME, NUL-terminated
            p++; // skip NUL
        }
        if (p >= end) return null;
        p++; // picture type
        if (enc == 1 || enc == 2) { // UTF-16 description, double-NUL terminated
            while (p + 1 < end && !(b[p] == 0 && b[p + 1] == 0)) p += 2;
            p += 2;
        } else {
            while (p < end && b[p] != 0) p++;
            p++;
        }
        if (p >= end) return null;
        byte[] img = new byte[end - p];
        System.arraycopy(b, p, img, 0, img.length);
        return isImageBytes(img) ? img : null;
    }

    /**
     * Embedded picture from an MP4/M4A head (moov/udta/meta/ilst/covr/data),
     * or null. Scans for the covr atom inside the bytes given (faststart
     * files carry moov at the head); image magic is verified.
     */
    public static byte[] parseMp4Cover(byte[] head) {
        if (head == null || head.length < 16) return null;
        for (int i = 4; i + 8 <= head.length; i++) {
            if (head[i] != 'c' || head[i + 1] != 'o' || head[i + 2] != 'v' || head[i + 3] != 'r')
                continue;
            int covrSize = ((head[i - 4] & 0xFF) << 24) | ((head[i - 3] & 0xFF) << 16)
                | ((head[i - 2] & 0xFF) << 8) | (head[i - 1] & 0xFF);
            int covrEnd = covrSize >= 8 ? Math.min(head.length, i - 4 + covrSize) : head.length;
            // first child should be the data atom: size + "data" + type/flags
            int d = i + 4;
            if (d + 16 > covrEnd || head[d + 4] != 'd' || head[d + 5] != 'a'
                    || head[d + 6] != 't' || head[d + 7] != 'a') continue;
            int dataSize = ((head[d] & 0xFF) << 24) | ((head[d + 1] & 0xFF) << 16)
                | ((head[d + 2] & 0xFF) << 8) | (head[d + 3] & 0xFF);
            int imgStart = d + 16;
            int imgEnd = dataSize >= 16 ? Math.min(covrEnd, d + dataSize) : covrEnd;
            if (imgEnd - imgStart < 12) continue;
            byte[] img = new byte[imgEnd - imgStart];
            System.arraycopy(head, imgStart, img, 0, img.length);
            if (isImageBytes(img)) return img;
        }
        return null;
    }

    /** Cover bytes from a cloud file head: ID3 APIC first, then MP4 covr. */
    public static byte[] parseHeadCover(byte[] head) {
        byte[] img = parseId3Cover(head);
        return img != null ? img : parseMp4Cover(head);
    }


    // ---------- v0.39 shadowing score ----------
    /** One aligned word: status 0 correct, 1 substituted, 2 missed, 3 extra. */
    public static class ShadowWord {
        public final String ref, hyp; public final int status;
        ShadowWord(String r,String h,int s){ref=r;hyp=h;status=s;}
    }
    public static class ShadowScore {
        public final java.util.List<ShadowWord> words=new java.util.ArrayList<>();
        public int score, accuracy, completeness, fluency, correct, refCount, hypCount;
        public String heard="";
    }
    static java.util.List<String> shadowTokens(String text){
        java.util.List<String> out=new java.util.ArrayList<>();
        if(text==null) return out;
        String t=text.toLowerCase(java.util.Locale.US).replace('\u2019', '\'')
            .replaceAll("<[^>]*>"," ").replaceAll("[^a-z0-9' ]"," ");
        for(String w:t.split("\\s+")){
            w=w.replaceAll("^'+|'+$","");
            if(!w.isEmpty()) out.add(w);
        }
        return out;
    }
    /**
     * Word-level Levenshtein alignment of reference vs recognized speech.
     * Score = accuracy (correct/ref, extra words penalized) weighted 70%
     * + completeness 20% + fluency (words-per-minute vs reference pace,
     * only when both durations known) 10%; without durations 80/20.
     */
    public static ShadowScore scoreShadowing(String refText,String hypText,
            long refMs,long hypMs){
        ShadowScore r=new ShadowScore();
        java.util.List<String> a=shadowTokens(refText), b=shadowTokens(hypText);
        r.refCount=a.size(); r.hypCount=b.size();
        r.heard=hypText==null?"":hypText.trim();
        int n=a.size(), m=b.size();
        int[][] d=new int[n+1][m+1];
        for(int i=0;i<=n;i++)d[i][0]=i;
        for(int j=0;j<=m;j++)d[0][j]=j;
        for(int i=1;i<=n;i++)for(int j=1;j<=m;j++){
            int sub=d[i-1][j-1]+(a.get(i-1).equals(b.get(j-1))?0:1);
            d[i][j]=Math.min(sub,Math.min(d[i-1][j]+1,d[i][j-1]+1));
        }
        java.util.List<ShadowWord> rev=new java.util.ArrayList<>();
        int i=n,j=m,correct=0,extra=0,matched=0;
        while(i>0||j>0){
            if(i>0&&j>0&&a.get(i-1).equals(b.get(j-1))
                    &&d[i][j]==d[i-1][j-1]){
                rev.add(new ShadowWord(a.get(i-1),b.get(j-1),0));
                correct++;matched++;i--;j--;
            }else if(i>0&&j>0&&d[i][j]==d[i-1][j-1]+1){
                rev.add(new ShadowWord(a.get(i-1),b.get(j-1),1));
                matched++;i--;j--;
            }else if(j>0&&(i==0||d[i][j]==d[i][j-1]+1)){
                rev.add(new ShadowWord("",b.get(j-1),3));extra++;j--;
            }else{
                rev.add(new ShadowWord(a.get(i-1),"",2));i--;
            }
        }
        java.util.Collections.reverse(rev); r.words.addAll(rev);
        r.correct=correct;
        if(n==0){r.score=0;r.accuracy=0;r.completeness=0;r.fluency=0;return r;}
        r.accuracy=Math.max(0,Math.round(100f*(correct-0.5f*extra)/n));
        r.completeness=Math.round(100f*matched/n);
        if(refMs>800&&hypMs>800&&m>0){
            double refWpm=n*60000.0/refMs, hypWpm=m*60000.0/hypMs;
            double ratio=hypWpm/refWpm;
            r.fluency=ratio>=1?100:Math.max(0,(int)Math.round(100*ratio));
            r.score=Math.round(r.accuracy*0.7f+r.completeness*0.2f+r.fluency*0.1f);
        }else{
            r.fluency=-1;
            r.score=Math.round(r.accuracy*0.8f+r.completeness*0.2f);
        }
        r.score=Math.max(0,Math.min(100,r.score));
        return r;
    }


    // ---------- v0.42: podcasts (Apple search + RSS subscribe) ----------
    // v0.41's fixed free-material sources (VOA/BBC/LibriVox UI) were
    // removed at the user's request; episodes already imported from them
    // are ordinary stream items and keep playing. Discovery is now the
    // keyless Apple iTunes Search API (media=podcast) plus pasted RSS
    // feed URLs; episode lists reuse the v0.41 RSS parser below. Tapping
    // an episode previews it as a TEMPORARY item that is never added to
    // the library; importing is explicit and de-duplicated by audio URL.
    public static final class Podcast {
        public String name = "", author = "", feedUrl = "", artworkUrl = "";
        public String genre = "", country = "";
        public int episodeCount = 0;
    }
    /** One-tap English-learning searches on the podcast screen. */
    public static final String[] PODCAST_QUICK_SEARCHES = {
        "BBC 6 Minute English", "VOA Learning English", "All Ears English",
        "Luke's English Podcast", "Culips English Podcast", "ESL Pod",
        "English learning", "TED Talks Daily",
    };
    /** Apple iTunes podcast search URL (no key, limit 30). */
    public static String itunesSearchUrl(String term) {
        try {
            return "https://itunes.apple.com/search?media=podcast"
                + "&entity=podcast&limit=30&term="
                + URLEncoder.encode(term == null ? "" : term.trim(), "UTF-8");
        } catch (Exception e) { return ""; }
    }
    /**
     * Parse iTunes Search JSON into podcasts. Entries without a feed URL
     * or a name are dropped (they cannot be opened), duplicates by feed
     * URL keep the first hit.
     */
    public static List<Podcast> parseItunesPodcasts(String json) {
        List<Podcast> out = new ArrayList<>();
        try {
            Map<String, Object> root = asMap(parseJson(json));
            for (Object o : asList(root.get("results"))) {
                Map<String, Object> m = asMap(o);
                Podcast pc = new Podcast();
                pc.name = asStr(m.get("collectionName")).trim();
                if (pc.name.isEmpty()) pc.name = asStr(m.get("trackName")).trim();
                pc.feedUrl = asStr(m.get("feedUrl")).trim();
                if (pc.name.isEmpty() || pc.feedUrl.isEmpty()) continue;
                boolean dup = false;
                for (Podcast q : out) if (q.feedUrl.equals(pc.feedUrl)) { dup = true; break; }
                if (dup) continue;
                pc.author = asStr(m.get("artistName")).trim();
                pc.artworkUrl = asStr(m.get("artworkUrl600")).trim();
                if (pc.artworkUrl.isEmpty()) pc.artworkUrl = asStr(m.get("artworkUrl100")).trim();
                if (pc.artworkUrl.isEmpty()) pc.artworkUrl = asStr(m.get("artworkUrl60")).trim();
                pc.genre = asStr(m.get("primaryGenreName")).trim();
                pc.country = asStr(m.get("country")).trim();
                pc.episodeCount = (int) asNum(m.get("trackCount"));
                out.add(pc);
            }
        } catch (Exception ignored) {}
        return out;
    }
    /**
     * Normalize a pasted RSS subscription: share text around the URL,
     * feed:// / podcast:// schemes and a missing scheme are tolerated;
     * anything that is not an http(s) URL with a dotted host -> "".
     */
    public static String normalizeFeedUrlInput(String raw) {
        if (raw == null) return "";
        String t = raw.trim();
        Matcher m = Pattern.compile("(?i)(?:https?|feed|podcast)://\\S+").matcher(t);
        if (m.find()) t = m.group();
        t = t.replaceAll("^[<\"'(]+", "").replaceAll("[>\"'),.;]+$", "").trim();
        String low = t.toLowerCase(java.util.Locale.ROOT);
        if (low.startsWith("feed://")) t = "https://" + t.substring(7);
        else if (low.startsWith("podcast://")) t = "https://" + t.substring(10);
        else if (!low.startsWith("http://") && !low.startsWith("https://")) {
            if (t.contains(" ") || !t.contains(".")) return "";
            t = "https://" + t;
        }
        try {
            java.net.URL u = new java.net.URL(t);
            String host = u.getHost();
            if (host == null || host.isEmpty()
                    || (!host.contains(".") && !"localhost".equals(host))) return "";
            return t;
        } catch (Exception e) { return ""; }
    }
    public static final class Episode {
        public String title = "", audioUrl = "", mime = "", desc = "";
        public String coverUrl = "", transcriptUrl = "";
        public long dateMs = 0, durationMs = 0, size = 0;
        public boolean isAudio() {
            if (audioUrl.isEmpty()) return false;
            String m = mime.toLowerCase(java.util.Locale.ROOT);
            if (m.startsWith("audio/") || m.startsWith("video/")) return true;
            String u = audioUrl.toLowerCase(java.util.Locale.ROOT);
            int q = u.indexOf('?'); if (q > 0) u = u.substring(0, q);
            return u.endsWith(".mp3") || u.endsWith(".m4a") || u.endsWith(".aac")
                || u.endsWith(".ogg") || u.endsWith(".opus") || u.endsWith(".wav")
                || u.endsWith(".mp4") || u.endsWith(".m4v");
        }
    }
    public static final class Feed {
        public String title = "", author = "", coverUrl = "";
        public List<Episode> episodes = new ArrayList<>();
    }

    private static String xmlUnescape(String s) {
        if (s == null) return "";
        String t = s.trim();
        if (t.startsWith("<![CDATA[") && t.endsWith("]]>"))
            t = t.substring(9, t.length() - 3);
        t = t.replaceAll("(?s)<!\\[CDATA\\[(.*?)\\]\\]>", "$1");
        t = t.replace("&lt;", "<").replace("&gt;", ">")
             .replace("&quot;", "\"").replace("&apos;", "'")
             .replace("&#39;", "'").replace("&nbsp;", " ");
        Matcher num = Pattern.compile("&#(\\d+);").matcher(t);
        StringBuffer sb = new StringBuffer();
        while (num.find()) {
            int cp = 0;
            try { cp = Integer.parseInt(num.group(1)); } catch (Exception ignored) {}
            num.appendReplacement(sb, Matcher.quoteReplacement(
                cp > 0 && cp < 0x110000 ? new String(Character.toChars(cp)) : ""));
        }
        num.appendTail(sb);
        return sb.toString().replace("&amp;", "&").trim();
    }

    private static String xmlTag(String block, String... names) {
        for (String name : names) {
            Matcher m = Pattern.compile("(?is)<" + Pattern.quote(name)
                + "(?:\\s[^>]*)?>(.*?)</" + Pattern.quote(name) + "\\s*>")
                .matcher(block);
            if (m.find()) {
                String v = xmlUnescape(m.group(1));
                if (!v.isEmpty()) return v;
            }
        }
        return "";
    }

    private static String xmlAttr(String tag, String attr) {
        Matcher m = Pattern.compile("(?i)" + Pattern.quote(attr)
            + "\\s*=\\s*\"([^\"]*)\"|" + Pattern.quote(attr) + "\\s*=\\s*'([^']*)'")
            .matcher(tag);
        if (!m.find()) return "";
        return xmlUnescape(m.group(1) != null ? m.group(1) : m.group(2));
    }

    /** itunes:duration: "3723", "62:03" or "1:02:03" -> ms (0 unknown). */
    public static long parseItunesDuration(String s) {
        if (s == null) return 0;
        String t = s.trim();
        if (t.isEmpty()) return 0;
        try {
            if (!t.contains(":")) return Math.round(Double.parseDouble(t) * 1000);
            long sec = 0;
            for (String part : t.split(":")) sec = sec * 60 + Long.parseLong(part.trim());
            return sec * 1000;
        } catch (Exception e) { return 0; }
    }

    /** RFC-822 pubDate -> epoch ms (0 unknown). */
    public static long parseRssDate(String s) {
        if (s == null || s.trim().isEmpty()) return 0;
        String[] fmts = {"EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz",
            "dd MMM yyyy HH:mm:ss Z", "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ"};
        String t = s.trim().replaceAll("(?i)\\bGMT\\b", "+0000")
            .replaceAll("(?i)\\bUTC\\b", "+0000");
        for (String f : fmts) {
            try {
                return new java.text.SimpleDateFormat(f, java.util.Locale.US)
                    .parse(t).getTime();
            } catch (Exception ignored) {}
        }
        return 0;
    }

    private static String stripHtml(String s) {
        if (s == null) return "";
        return xmlUnescape(s).replaceAll("(?is)<[^>]+>", " ")
            .replaceAll("\\s+", " ").trim();
    }

    /**
     * Parse a podcast RSS feed (regex-based, JVM-testable): channel
     * title/author/cover + items with enclosure audio, itunes tags and
     * podcast:transcript links. Non-audio items are kept with empty
     * audioUrl so the UI can explain, callers filter via isAudio().
     */
    public static Feed parseRssFeed(String xml) {
        Feed feed = new Feed();
        if (xml == null || xml.trim().isEmpty()) return feed;
        String head = xml;
        int firstItem = xml.toLowerCase(java.util.Locale.ROOT).indexOf("<item");
        if (firstItem > 0) head = xml.substring(0, firstItem);
        feed.title = stripHtml(xmlTag(head, "title"));
        feed.author = stripHtml(xmlTag(head, "itunes:author", "author",
            "itunes:owner", "managingEditor"));
        Matcher img = Pattern.compile("(?is)<itunes:image\\b[^>]*>").matcher(head);
        if (img.find()) feed.coverUrl = xmlAttr(img.group(), "href");
        if (feed.coverUrl.isEmpty()) {
            String imgBlock = xmlTag(head, "image");
            feed.coverUrl = xmlTag(imgBlock, "url");
        }
        Matcher items = Pattern.compile("(?is)<item(?:\\s[^>]*)?>(.*?)</item\\s*>")
            .matcher(xml);
        while (items.find()) {
            String b = items.group(1);
            Episode e = new Episode();
            e.title = stripHtml(xmlTag(b, "title"));
            if (e.title.isEmpty()) e.title = "未命名单集";
            e.desc = stripHtml(xmlTag(b, "itunes:summary", "description",
                "content:encoded"));
            if (e.desc.length() > 300) e.desc = e.desc.substring(0, 300);
            e.dateMs = parseRssDate(xmlTag(b, "pubDate", "dc:date"));
            e.durationMs = parseItunesDuration(xmlTag(b, "itunes:duration"));
            Matcher enc = Pattern.compile("(?is)<enclosure\\b[^>]*>").matcher(b);
            if (enc.find()) {
                e.audioUrl = xmlAttr(enc.group(), "url");
                e.mime = xmlAttr(enc.group(), "type");
                try { e.size = Long.parseLong(xmlAttr(enc.group(), "length")); }
                catch (Exception ignored) {}
            }
            if (e.audioUrl.isEmpty()) { // some feeds use media:content
                Matcher mc = Pattern.compile("(?is)<media:content\\b[^>]*>").matcher(b);
                if (mc.find()) {
                    e.audioUrl = xmlAttr(mc.group(), "url");
                    e.mime = xmlAttr(mc.group(), "type");
                }
            }
            Matcher eimg = Pattern.compile("(?is)<itunes:image\\b[^>]*>").matcher(b);
            e.coverUrl = eimg.find() ? xmlAttr(eimg.group(), "href") : feed.coverUrl;
            Matcher tr = Pattern.compile("(?is)<podcast:transcript\\b[^>]*>").matcher(b);
            String best = "";
            while (tr.find()) {
                String url = xmlAttr(tr.group(), "url");
                String type = xmlAttr(tr.group(), "type").toLowerCase(java.util.Locale.ROOT);
                if (url.isEmpty()) continue;
                if (type.contains("vtt") || type.contains("srt")
                        || url.toLowerCase(java.util.Locale.ROOT).contains(".vtt")
                        || url.toLowerCase(java.util.Locale.ROOT).contains(".srt")) {
                    best = url; break;
                }
                if (best.isEmpty() && (type.contains("json") || type.contains("text")))
                    best = url;
            }
            e.transcriptUrl = best;
            feed.episodes.add(e);
        }
        return feed;
    }

    /** Title/desc keyword filter for RSS episode lists (all words must hit). */
    public static List<Episode> filterEpisodes(List<Episode> eps, String query) {
        List<Episode> out = new ArrayList<>();
        if (eps == null) return out;
        String q = query == null ? "" : query.trim().toLowerCase(java.util.Locale.ROOT);
        if (q.isEmpty()) { out.addAll(eps); return out; }
        String[] words = q.split("\\s+");
        for (Episode e : eps) {
            String hay = (e.title + " " + e.desc).toLowerCase(java.util.Locale.ROOT);
            boolean ok = true;
            for (String w : words) if (!hay.contains(w)) { ok = false; break; }
            if (ok) out.add(e);
        }
        return out;
    }

    /** Dedup key: direct audio URL already in the library. */
    public static boolean streamUrlExists(List<Item> items, String audioUrl) {
        if (audioUrl == null || audioUrl.isEmpty()) return false;
        for (Item it : items)
            if (audioUrl.equals(it.streamUrl)) return true;
        return false;
    }

    /** Build a library item from a podcast episode; category = group. */
    public static Item materialItem(String sourceName, String group, Episode e,
            String id, long nowMs) {
        Item it = new Item();
        it.id = id;
        it.title = e.title;
        it.source = sourceName == null || sourceName.isEmpty() ? "播客" : sourceName;
        it.group = group == null || group.trim().isEmpty() ? it.source : group.trim();
        it.streamUrl = e.audioUrl;
        it.coverUrl = e.coverUrl;
        it.transcriptUrl = e.transcriptUrl;
        it.size = e.size;
        it.durationMs = e.durationMs;
        it.dateMs = e.dateMs > 0 ? e.dateMs : nowMs;
        it.downloaded = false;
        it.path = "";
        return it;
    }

    // Preview (试听) items live only in memory: id carries this prefix,
    // they are never added to the library list, so saveItems() can never
    // persist them and the material library stays unpolluted.
    public static final String PREVIEW_ID_PREFIX = "preview_";
    public static boolean isPreviewItem(Item it) {
        return it != null && it.id != null && it.id.startsWith(PREVIEW_ID_PREFIX);
    }
    /** Temporary stream item for previewing one episode without importing. */
    public static Item previewItem(String podcastName, Episode e, long nowMs) {
        Item it = materialItem("播客试听", podcastName, e,
            PREVIEW_ID_PREFIX + Integer.toHexString(
                (e == null ? "" : e.audioUrl).hashCode()), nowMs);
        return it;
    }
    /**
     * Import episodes into the library (category = podcast name),
     * skipping non-audio and audio URLs already present — including
     * duplicates inside the same batch. Returns how many were added;
     * the caller persists (saveItems / ensureCategory).
     */
    public static int importEpisodes(List<Item> items, String sourceName,
            String group, List<Episode> eps, long nowMs) {
        int added = 0;
        if (items == null || eps == null) return 0;
        for (Episode e : eps) {
            if (e == null || !e.isAudio() || streamUrlExists(items, e.audioUrl))
                continue;
            String id = "pod" + nowMs + "_" + added + "_"
                + Integer.toHexString(e.audioUrl.hashCode());
            int suffix = 0;
            boolean clash = true;
            while (clash) {
                clash = false;
                for (Item it : items) if (id.equals(it.id)) { clash = true; break; }
                if (clash) id = id + "_" + (++suffix);
            }
            items.add(materialItem(sourceName, group, e, id, nowMs));
            added++;
        }
        return added;
    }
    /** Plain-language network hint; Apple/podcast hosts are overseas. */
    public static String podcastNetError(String what, String detail) {
        return what + "失败：" + (detail == null ? "" : detail)
            + "\n\nApple 播客搜索和多数播客服务器在境外，大陆网络可能直连不通，"
            + "可以检查网络、稍后重试，或在能访问外网的网络（如已开启的代理/VPN）下再试。"
            + "已导入并下载到本地的材料不受影响，可离线听。";
    }
    /** Kept name for stream-playback failures of imported episodes. */
    public static String materialNetError(String what, String detail) {
        return podcastNetError(what, detail);
    }

}
