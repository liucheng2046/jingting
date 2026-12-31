import com.uc.jingting.Core;
import java.util.List;
import java.util.Map;

public class CoreTest {
    static void check(boolean ok, String name) {
        System.out.println((ok ? "PASS " : "FAIL ") + name);
        if (!ok) System.exit(1);
    }
    public static void main(String[] a) throws Exception {
        List<Core.Cue> srt = Core.parseSubtitles("1\n00:00:01,000 --> 00:00:03,500\nHello world.\n\n2\n00:00:04,000 --> 00:00:06,000\nHow are you?\n");
        check(srt.size() == 2 && srt.get(0).startMs == 1000 && srt.get(1).text.equals("How are you?"), "srt");
        List<Core.Cue> vtt = Core.parseSubtitles("WEBVTT\n\n00:00:01.000 --> 00:00:02.000\nHi there.\n");
        check(vtt.size() == 1 && vtt.get(0).endMs == 2000, "vtt");
        List<Core.Cue> lrc = Core.parseSubtitles("[00:05.50]First line\n[00:09.00]Second line\n");
        check(lrc.size() == 2 && lrc.get(0).startMs == 5500 && lrc.get(0).endMs == 9000, "lrc");
        check(Core.cuesToSrt(srt).contains("00:00:01,000 --> 00:00:03,500"), "toSrt");

        String verbose = "{\"text\":\"Hello world. How are you?\",\"segments\":["
            + "{\"start\":0.0,\"end\":1.8,\"text\":\" Hello world.\"},"
            + "{\"start\":2.0,\"end\":3.4,\"text\":\" How are you?\"}]}";
        List<Core.Cue> ai = Core.parseTranscription(verbose);
        check(ai.size() == 2 && ai.get(1).startMs == 2000 && ai.get(0).text.equals("Hello world."), "verbose_json");
        check(Core.parseTranscription("1\n00:00:00,000 --> 00:00:01,000\nSrt fallback\n").size() == 1, "srt fallback");

        check(Core.baiduAuthorizeUrl("AK", "oob").contains("client_id=AK")
            && Core.baiduAuthorizeUrl("AK", "oob").contains("scope=basic,netdisk"), "authorize url");
        check(Core.baiduTokenUrl("AK", "SK", "CODE", "oob").contains("grant_type=authorization_code"), "token url");
        check(Core.baiduListUrl("AT", "/英语 材料", 0).contains("method=list"), "list url");
        check(Core.baiduFilemetasUrl("AT", 123).contains("dlink=1"), "filemetas url");
        check("abc123".equals(Core.extractCode("https://x/?code=abc123&state=1")), "extract code");

        Map<String, String> tok = Core.parseTokenResponse(
            "{\"access_token\":\"AT1\",\"refresh_token\":\"RT1\",\"expires_in\":2592000}");
        check("AT1".equals(tok.get("access_token")) && "RT1".equals(tok.get("refresh_token")), "token parse");

        String list = "{\"errno\":0,\"list\":["
            + "{\"fs_id\":111,\"path\":\"/英语/lesson1.mp3\",\"server_filename\":\"lesson1.mp3\",\"isdir\":0,\"size\":2048},"
            + "{\"fs_id\":112,\"path\":\"/英语/子目录\",\"server_filename\":\"子目录\",\"isdir\":1,\"size\":0}]}";
        List<Core.BaiduFile> files = Core.parseBaiduList(list);
        check(files.size() == 2 && files.get(0).fsId == 111 && files.get(1).isDir
            && Core.isMedia(files.get(0).name), "baidu list parse");
        check(Core.baiduErrno(list) == 0, "errno");
        String metas = "{\"errno\":0,\"list\":[{\"fs_id\":111,\"dlink\":\"https://d.pcs.baidu.com/file/xyz\"}]}";
        check(Core.parseDlink(metas).startsWith("https://d.pcs.baidu.com/"), "dlink parse");
        check(Core.isSubtitle("a.SRT") && !Core.isMedia("a.txt"), "ext check");

        // v0.2 bilingual alignment by overlap + nearest fallback
        List<Core.Cue> en = Core.parseSubtitles(
            "1\n00:00:00,000 --> 00:00:03,000\nGood morning.\n\n"
            + "2\n00:00:03,000 --> 00:00:06,000\nHow is the weather today?\n\n"
            + "3\n00:00:20,000 --> 00:00:23,000\nFar away line.\n");
        List<Core.Cue> zh = Core.parseSubtitles(
            "1\n00:00:00,200 --> 00:00:02,800\n早上好。\n\n"
            + "2\n00:00:03,100 --> 00:00:05,900\n今天天气怎么样？\n");
        check(Core.alignTranslations(en, zh) == 2
            && en.get(0).translation.equals("早上好。")
            && en.get(1).translation.contains("天气")
            && en.get(2).translation.isEmpty(), "align translations");

        // v0.2 library items round-trip, grouping, sorting
        Core.Item ia = new Core.Item();
        ia.id = "a1"; ia.title = "Lesson B"; ia.path = "/x/b.mp3"; ia.group = "对话";
        ia.dateMs = 2000; ia.playCount = 3; ia.favorite = true; ia.size = 2048;
        Core.Item ib = new Core.Item();
        ib.id = "b2"; ib.title = "Lesson A"; ib.path = "/x/a.mp3"; ib.group = "讲解";
        ib.dateMs = 1000; ib.source = "百度网盘";
        List<Core.Item> items = Core.itemsFromJson(Core.itemsToJson(java.util.Arrays.asList(ia, ib)));
        check(items.size() == 2 && items.get(0).favorite && items.get(0).playCount == 3
            && items.get(1).source.equals("百度网盘"), "items json roundtrip");
        check(Core.groupsOf(items).toString().equals("[全部, 对话, 讲解, 收藏]"), "groups");
        check(Core.filterGroup(items, "收藏").size() == 1
            && Core.filterGroup(items, "全部").size() == 2
            && Core.filterGroup(items, "讲解").get(0).id.equals("b2"), "filter group");
        check(Core.sortItems(items, Core.SORT_RECOMMENDED).get(0).title.equals("Lesson A")
            && Core.sortItems(items, Core.SORT_TIME_OLD).get(0).title.equals("Lesson A")
            && Core.sortItems(items, Core.SORT_TIME_NEW).get(0).title.equals("Lesson B"),
            "sort items");

        // v0.2 chapters
        List<Core.Cue> many = new java.util.ArrayList<>();
        for (int i = 0; i < 25; i++) many.add(new Core.Cue(i * 10000L, i * 10000L + 9000, "Sentence number " + i + " here."));
        List<Core.Chapter> byCount = Core.splitByCount(many, 10);
        check(byCount.size() == 3 && byCount.get(2).fromCue == 20 && byCount.get(2).toCue == 24, "chapters by count");
        List<Core.Chapter> byMin = Core.splitByMinutes(many, 1);
        check(byMin.size() == 5 && byMin.get(0).toCue == 5 && byMin.get(4).toCue == 24, "chapters by minutes");
        check(Core.splitByCount(many, 0).size() == 1 && Core.splitByMinutes(new java.util.ArrayList<>(), 1).isEmpty(), "chapters edge");

        // v0.2 play modes
        check(Core.nextTrack(0, 3, Core.MODE_SEQUENCE, 0) == 1
            && Core.nextTrack(2, 3, Core.MODE_SEQUENCE, 0) == -1, "mode sequence");
        check(Core.nextTrack(1, 3, Core.MODE_LOOP_ONE, 0) == 1, "mode loop one");
        check(Core.nextTrack(0, 3, Core.MODE_SHUFFLE, 0.0) == 1
            && Core.nextTrack(2, 3, Core.MODE_SHUFFLE, 0.99) == 1
            && Core.nextTrack(0, 1, Core.MODE_SHUFFLE, 0.5) == 0, "mode shuffle");

        // v0.2 stats + chat helpers
        check(Core.totalWords(en) == 10 && Core.uniqueWords(en) == 10 && Core.wordsPerMinute(en) > 0, "word stats");
        check(Core.fmtSize(744600).contains("KB") && Core.fmtSize(6900000).contains("MB"), "fmt size");
        String req = Core.chatRequestJson("m1", "sys \"q\"", "line1\nline2");
        check(req.contains("\\\"q\\\"") && req.contains("line1\\nline2"), "chat request json");
        String resp = "{\"choices\":[{\"message\":{\"content\":\"1. 早上好。\\n2、今天天气怎么样？\"}}]}";
        Map<Integer, String> lines = Core.parseNumberedLines(Core.parseChatContent(resp));
        check(lines.size() == 2 && lines.get(2).contains("天气"), "chat parse + numbered lines");
        // v0.3: old v0.2 item JSON (no cloud fields) still loads with defaults
        String oldJson = "[{\"id\":\"x1\",\"title\":\"Old\",\"path\":\"/m/old.mp3\",\"source\":\"本地\","
            + "\"group\":\"默认分组\",\"size\":10,\"durationMs\":1000,\"dateMs\":5,\"lastPosMs\":0,"
            + "\"playCount\":2,\"favorite\":false,\"downloaded\":true}]";
        List<Core.Item> oldItems = Core.itemsFromJson(oldJson);
        check(oldItems.size() == 1 && oldItems.get(0).group.equals(Core.DEFAULT_GROUP)
            && oldItems.get(0).cloudPath.isEmpty() && !oldItems.get(0).isCloud()
            && oldItems.get(0).playCount == 2, "v0.2 json compat");

        // v0.3: cloud item JSON round-trip
        Core.Item ci = new Core.Item();
        ci.id = "bd123"; ci.title = "Lesson 1"; ci.group = "字幕视频版"; ci.source = "百度网盘";
        ci.downloaded = false; ci.cloudPath = "/英语/字幕视频版/Lesson 1.mp4"; ci.cloudFsId = 123;
        ci.subEnPath = "/英语/字幕视频版/Lesson 1.en.srt"; ci.subEnFsId = 124;
        ci.subZhPath = "/英语/字幕视频版/Lesson 1.zh.srt"; ci.subZhFsId = 125;
        List<Core.Item> ciBack = Core.itemsFromJson(Core.itemsToJson(java.util.Arrays.asList(ci)));
        check(ciBack.size() == 1 && ciBack.get(0).isCloud() && !ciBack.get(0).downloaded
            && ciBack.get(0).cloudFsId == 123 && ciBack.get(0).subZhFsId == 125
            && ciBack.get(0).group.equals("字幕视频版"), "cloud item roundtrip");

        // v0.3: subtitle pairing (exact, .en/.zh suffix, other dir ignored, prefix guard)
        java.util.function.BiFunction<String, Long, Core.BaiduFile> bf = (path, id) -> {
            Core.BaiduFile f = new Core.BaiduFile();
            f.path = path; f.fsId = id;
            f.name = path.substring(path.lastIndexOf('/') + 1);
            return f;
        };
        List<Core.BaiduFile> media = java.util.Arrays.asList(
            bf.apply("/英语/字幕视频版/Lesson 1.mp4", 1L),
            bf.apply("/英语/字幕视频版/Lesson 2.mp4", 2L),
            bf.apply("/英语/0004/intro.mp3", 3L));
        List<Core.BaiduFile> subs = java.util.Arrays.asList(
            bf.apply("/英语/字幕视频版/Lesson 1.en.srt", 11L),
            bf.apply("/英语/字幕视频版/Lesson 1.zh.srt", 12L),
            bf.apply("/英语/字幕视频版/Lesson 2.srt", 13L),
            bf.apply("/英语/字幕视频版/Lesson 10.srt", 14L),
            bf.apply("/英语/其他/intro.srt", 15L));
        Map<String, Core.BaiduFile[]> pairs = Core.pairSubtitles(media, subs);
        check(pairs.size() == 2
            && pairs.get("/英语/字幕视频版/Lesson 1.mp4")[0].fsId == 11
            && pairs.get("/英语/字幕视频版/Lesson 1.mp4")[1].fsId == 12
            && pairs.get("/英语/字幕视频版/Lesson 2.mp4")[0].fsId == 13
            && pairs.get("/英语/字幕视频版/Lesson 2.mp4")[1] == null, "subtitle pairing");

        // v0.3: batch import plan + dedup on re-import + subtitle backfill
        Core.ImportPlan plan = Core.planImport(new java.util.ArrayList<>(), media, subs, "字幕视频版", 999000L);
        check(plan.newItems.size() == 3 && plan.skipped == 0 && plan.pairedSubs == 2
            && plan.newItems.get(0).group.equals("字幕视频版")
            && !plan.newItems.get(0).downloaded && plan.newItems.get(0).path.isEmpty()
            && plan.newItems.get(0).subZhFsId == 12
            && plan.newItems.get(2).dateMs == 999000L, "import plan");
        List<Core.BaiduFile> subs2 = new java.util.ArrayList<>(subs);
        subs2.add(bf.apply("/英语/0004/intro_中文.srt", 16L));
        Core.ImportPlan plan2 = Core.planImport(plan.newItems, media, subs2, "字幕视频版", 1000000L);
        check(plan2.newItems.isEmpty() && plan2.skipped == 3 && plan2.updatedSubs == 1
            && plan.newItems.get(2).subZhFsId == 16, "import dedup + backfill");

        // v0.3: categories (counts, saved empty category, rename, delete keeps items)
        List<Core.Item> lib = new java.util.ArrayList<>(plan.newItems);
        Map<String, Integer> counts = Core.categoryCounts(lib);
        check(counts.get("全部") == 3 && counts.get("字幕视频版") == 3 && counts.get("收藏") == 0,
            "category counts");
        check(Core.groupsOf(lib, java.util.Arrays.asList("空分类", "字幕视频版")).toString()
            .equals("[全部, 空分类, 字幕视频版, 收藏]"), "groups with saved categories");
        check(Core.renameCategory(lib, "字幕视频版", "视频课") == 3
            && lib.get(0).group.equals("视频课"), "rename category");
        check(Core.deleteCategory(lib, "视频课") == 3 && lib.size() == 3
            && lib.get(0).group.equals(Core.DEFAULT_GROUP), "delete category keeps items");
        check(Core.folderNameOf("/英语/字幕视频版").equals("字幕视频版")
            && Core.folderNameOf("/").equals("百度网盘")
            && Core.dirOf("/a/b/c.mp3").equals("/a/b"), "folder name helpers");

        // v0.3: baidu list parses server_mtime
        List<Core.BaiduFile> timed = Core.parseBaiduList("{\"errno\":0,\"list\":[{\"fs_id\":9,"
            + "\"path\":\"/a.mp3\",\"server_filename\":\"a.mp3\",\"isdir\":0,\"size\":1,"
            + "\"server_mtime\":1700000000}]}");
        check(timed.get(0).mtime == 1700000000L, "baidu mtime parse");

        // v0.4: streaming URL + headers
        check(Core.streamUrl("https://d.pcs.baidu.com/file/abc?fid=1", "tok en")
            .equals("https://d.pcs.baidu.com/file/abc?fid=1&access_token=tok+en"), "stream url appends token");
        check(Core.streamUrl("https://d.pcs.baidu.com/file/abc", "t")
            .equals("https://d.pcs.baidu.com/file/abc?access_token=t"), "stream url no query");
        check(Core.streamUrl("https://x/y?access_token=old", "new")
            .equals("https://x/y?access_token=old"), "stream url keeps existing token");
        check(Core.streamUrl("", "t").isEmpty(), "stream url empty dlink");
        check("pan.baidu.com".equals(Core.streamHeaders().get("User-Agent")), "stream headers UA");
        check(Core.isVideoName("/英语/lesson.MP4") && !Core.isVideoName("a.mp3")
            && !Core.isVideoName(null), "isVideoName");

        // v0.4: translation cache keys + prompts
        check(Core.translationCacheKey("Taken", "Is this seat taken?")
            .equals(Core.translationCacheKey("taken", "  is this seat taken? ")), "word cache key normalized");
        check(!Core.translationCacheKey("taken", "Is this seat taken?")
            .equals(Core.translationCacheKey("taken", "It was taken yesterday.")), "word cache key context-sensitive");
        check(!Core.translationCacheKey("taken", "x").equals(Core.sentenceCacheKey("x")),
            "word vs sentence cache key");
        check(Core.wordTranslateUser("taken", "Is this seat taken?").contains("taken")
            && Core.wordTranslateUser("taken", "Is this seat taken?").contains("seat"),
            "word translate prompt");
        check(Core.wordTranslateSystem().contains("语境") && Core.sentenceTranslateSystem().contains("译文"),
            "translate system prompts");


        // v0.5: AI subtitle plan for cloud items (regression: streaming item blocked)
        check(Core.transcriptionPlan(false, true, 1024).equals("download"), "ai plan cloud downloads first");
        check(Core.transcriptionPlan(true, true, 1024).equals("local"), "ai plan local file");
        check(Core.transcriptionPlan(false, false, 1024).equals("missing"), "ai plan missing");
        check(Core.transcriptionPlan(false, true, 26L * 1048576).equals("too_big"), "ai plan over 25MB");
        check(Core.transcriptionPlan(true, false, 25L * 1048576).equals("local"), "ai plan exactly 25MB ok");
        check(Core.aiErrorMessage(429, "{}").contains("额度"), "ai error 429 quota");
        check(Core.aiErrorMessage(401, "{}").contains("Key"), "ai error 401 key");
        check(Core.aiErrorMessage(413, "").contains("25MB"), "ai error 413 size");
        check(Core.aiErrorMessage(404, "").contains("Base URL"), "ai error 404 base");
        check(Core.aiErrorMessage(500, "boom").contains("500"), "ai error generic");

        // v0.5: streaming cache / prefetch / dlink reuse policy
        check(Core.shouldCacheWhileStreaming(1024 * 1024), "cache small file while streaming");
        check(!Core.shouldCacheWhileStreaming(200L * 1048576), "no whole-cache for big file");
        check(Core.shouldPrefetchDownload(1024 * 1024)
            && !Core.shouldPrefetchDownload(0)
            && !Core.shouldPrefetchDownload(64L * 1048576), "prefetch download size gate");
        check(Core.dlinkFresh(1000, 1000 + 60_000), "dlink fresh within ttl");
        check(!Core.dlinkFresh(1000, 1000 + Core.DLINK_TTL_MS), "dlink stale after ttl");
        check(!Core.dlinkFresh(0, 1000), "dlink never fetched");
        check(Core.prefetchIndex(0, 10, Core.MODE_SEQUENCE) == 1, "prefetch next");
        check(Core.prefetchIndex(9, 10, Core.MODE_SEQUENCE) == 0, "prefetch wraps");
        check(Core.prefetchIndex(0, 10, Core.MODE_LOOP_ONE) == -1, "prefetch none loop-one");
        check(Core.prefetchIndex(0, 1, Core.MODE_SEQUENCE) == -1, "prefetch none single");


        // v0.6: batched translation prompt / numbering / misalignment guard
        List<Core.Cue> tc = new java.util.ArrayList<>();
        for (int i = 0; i < 60; i++) tc.add(new Core.Cue(i * 3000L, i * 3000L + 2500, "Sentence " + (i + 1) + "."));
        tc.get(0).translation = "已有译文。";
        List<Integer> miss = Core.missingTranslationIndexes(tc);
        check(miss.size() == 59 && miss.get(0) == 1, "missing translation indexes skip existing");
        List<List<Integer>> batches = Core.translationBatches(miss, Core.TRANSLATE_BATCH);
        check(batches.size() == 4 && batches.get(0).size() == 15 && batches.get(3).size() == 14,
            "translation batches of 15 (v0.18 concurrent)");
        check(Core.translationBatches(new java.util.ArrayList<>(), 25).isEmpty()
            && Core.translationBatches(miss, 0).get(0).size() == 15, "translation batches edge");
        String prompt = Core.batchTranslateUser(tc, batches.get(0));
        check(prompt.contains("2. Sentence 2.") && prompt.contains("16. Sentence 16.")
            && Core.batchTranslateSystem().contains("不要合并"), "batch translate prompt global numbering");
        // reply with markdown, a wrapped line, an out-of-range number and a missing line
        Map<Integer, String> reply = Core.parseNumberedLines(
            "```\n**2.** 第二句。\n3、第三句，\n继续。\n999. 不该出现。\n```");
        check(reply.size() == 3 && reply.get(3).equals("第三句，继续。"), "numbered parse markdown/wrap");
        int applied = Core.applyNumberedTranslations(tc, reply, batches.get(0));
        check(applied == 2 && tc.get(1).translation.equals("第二句。")
            && tc.get(0).translation.equals("已有译文。"), "apply translations aligned, existing kept");
        check(Core.stillMissing(tc, batches.get(0)).size() == 13
            && Core.stillMissing(tc, batches.get(0)).get(0) == 3, "still missing for retry");
        // retry reply fills the rest of the batch; unrequested numbers ignored
        Map<Integer, String> retry = new java.util.LinkedHashMap<>();
        for (int idx : Core.stillMissing(tc, batches.get(0))) retry.put(idx + 1, "译文" + (idx + 1));
        retry.put(1, "不许覆盖");
        check(Core.applyNumberedTranslations(tc, retry, batches.get(0)) == 13
            && tc.get(0).translation.equals("已有译文。")
            && Core.stillMissing(tc, batches.get(0)).isEmpty(), "retry fills batch, no overwrite");


        // v0.7: cue gestures (tap plays, long-press translates by default)
        check(Core.cueGestureAction(true, Core.WORD_TAP_LONG_PRESS, Core.GESTURE_TAP).equals("play"),
            "gesture tap on english plays in long-press mode");
        check(Core.cueGestureAction(true, Core.WORD_TAP_LONG_PRESS, Core.GESTURE_LONG_PRESS).equals("word"),
            "gesture long-press word translates");
        check(Core.cueGestureAction(true, Core.WORD_TAP_LONG_PRESS, Core.GESTURE_DOUBLE_TAP).equals("word"),
            "gesture double-tap word translates");
        check(Core.cueGestureAction(true, Core.WORD_TAP_CLICK, Core.GESTURE_TAP).equals("word"),
            "gesture legacy click mode tap translates");
        check(Core.cueGestureAction(false, Core.WORD_TAP_LONG_PRESS, Core.GESTURE_TAP).equals("play")
            && Core.cueGestureAction(false, Core.WORD_TAP_LONG_PRESS, Core.GESTURE_LONG_PRESS).equals("sentence"),
            "gesture chinese tap plays, long-press sentence");

        // v0.7: search / category stats / library stats / recent / cover / progress
        List<Core.Item> lib7 = new java.util.ArrayList<>();
        Core.Item a1 = new Core.Item(); a1.id = "a1"; a1.title = "EnglishPod 0001"; a1.group = "EnglishPod365";
        a1.source = "百度网盘"; a1.cloudPath = "/ep/0001.mp3"; a1.downloaded = false;
        a1.playCount = 3; a1.dateMs = 3000; a1.durationMs = 60000; a1.lastPosMs = 15000; a1.favorite = true;
        Core.Item a2 = new Core.Item(); a2.id = "a2"; a2.title = "raz level A"; a2.group = "Raz";
        a2.source = "本地"; a2.playCount = 0; a2.dateMs = 5000;
        Core.Item a3 = new Core.Item(); a3.id = "a3"; a3.title = "EnglishPod 0002"; a3.group = "EnglishPod365";
        a3.source = "百度网盘"; a3.cloudPath = "/ep/0002.mp3"; a3.downloaded = true;
        a3.playCount = 1; a3.dateMs = 9000;
        lib7.add(a1); lib7.add(a2); lib7.add(a3);
        check(Core.searchItems(lib7, "englishpod").size() == 2, "search title case-insensitive");
        check(Core.searchItems(lib7, "Raz").size() == 1 && Core.searchItems(lib7, " 百度 ").size() == 2
            && Core.searchItems(lib7, "").size() == 3 && Core.searchItems(lib7, "zzz").isEmpty(),
            "search category/source/blank/none");
        List<Core.CategoryStat> stats = Core.categoryStats(lib7,
            java.util.Arrays.asList("EnglishPod365", "空分类", "全部"));
        check(stats.size() == 3 && stats.get(0).count == 2 && stats.get(0).playedCount == 2
            && stats.get(0).totalPlays == 4 && stats.get(0).latestMs == 9000
            && stats.get(1).name.equals("空分类") && stats.get(1).count == 0,
            "category stats incl empty, all excluded");
        Core.LibraryStat ls = Core.libraryStats(lib7);
        check(ls.total == 3 && ls.playedItems == 2 && ls.favorites == 1 && ls.downloaded == 2
            && ls.cloud == 2 && ls.totalPlays == 4, "library stats");
        List<Core.Item> recent = Core.recentItems(lib7, "a3", 5);
        check(recent.size() == 2 && recent.get(0).id.equals("a3") && recent.get(1).id.equals("a1"),
            "recent last first then most played");
        check(Core.recentItems(lib7, "a3", 1).size() == 1, "recent limit");
        check(Core.coverColorIndex("EnglishPod365", 6) == Core.coverColorIndex("EnglishPod365", 6)
            && Core.coverColorIndex(null, 6) >= 0 && Core.coverColorIndex("x", 0) == 0,
            "cover colour stable");
        check(Core.progressPercent(a1) == 25 && Core.progressPercent(a2) == 0
            && Core.progressPercent(null) == 0, "progress percent");

        // v0.9: batch selection + deletion plan
        java.util.Set<String> sel = new java.util.HashSet<>();
        check(Core.toggleSelection(sel, "a1") && sel.size() == 1
            && !Core.toggleSelection(sel, "a1") && sel.isEmpty()
            && !Core.toggleSelection(sel, ""), "toggle selection");
        Core.Item sample = new Core.Item(); sample.id = "sample"; sample.title = "示例";
        List<Core.Item> scope = new java.util.ArrayList<>(lib7);
        scope.add(sample);
        check(Core.selectAllVisible(sel, scope) == 3 && sel.size() == 3
            && !sel.contains("sample"), "select all visible scope skips sample");
        check(Core.allVisibleSelected(sel, scope)
            && !Core.allVisibleSelected(sel, java.util.Arrays.asList(sample)),
            "all visible selected");
        sel.add("outside");
        Core.pruneSelection(sel, lib7);
        check(sel.size() == 3 && !sel.contains("outside"), "prune selection to scope");
        // deletion plan: cloud vs downloaded, local bytes, current, favorites
        a3.path = "/data/data/com.uc.jingting/files/media/ep2.mp3";
        Map<String, Long> localBytes = new java.util.HashMap<>();
        localBytes.put("a1", 2048L);       // subtitles only (cloud, not downloaded)
        localBytes.put("a3", 1048576L);    // downloaded media + subtitles
        Core.DeletePlan plan9 = Core.planDeletion(scope,
            new java.util.HashSet<>(java.util.Arrays.asList("a1", "a3", "sample", "ghost")),
            localBytes, "a3");
        check(plan9.count == 2 && plan9.cloudCount == 2 && plan9.downloadedCount == 1
            && plan9.favoriteCount == 1 && plan9.localBytes == 1048576L + 2048L
            && plan9.includesCurrent, "delete plan summary");
        check(!Core.planDeletion(scope, sel, localBytes, "zz").includesCurrent
            && Core.planDeletion(scope, new java.util.HashSet<>(), null, "").count == 0,
            "delete plan current/empty");
        List<Core.Item> lib9 = new java.util.ArrayList<>(scope);
        List<Core.Item> removed9 = Core.removeItems(lib9,
            new java.util.HashSet<>(java.util.Arrays.asList("a1", "a3", "sample")));
        check(removed9.size() == 2 && lib9.size() == 2
            && lib9.get(0).id.equals("a2") && lib9.get(1).id.equals("sample"),
            "remove items keeps others and sample");
        check(Core.isAppPrivatePath("/data/data/com.uc.jingting/files/media/a.mp3",
                "/data/data/com.uc.jingting/files")
            && !Core.isAppPrivatePath("/storage/emulated/0/Music/a.mp3",
                "/data/data/com.uc.jingting/files")
            && !Core.isAppPrivatePath("/data/data/com.uc.jingting/files/../secret",
                "/data/data/com.uc.jingting/files")
            && !Core.isAppPrivatePath("", "/data/files"), "app-private path guard");

        // v0.32: filter chips trimmed to five; removed 有字幕 value and
        // out-of-range values fall back to 全部状态 (upgrade safety)
        check(Core.STATUS_FILTERS.length == 5
            && Core.STATUS_FILTER_NAMES.length == 5
            && Core.STATUS_FILTER_NAMES[0].equals("全部状态")
            && Core.STATUS_FILTER_NAMES[4].equals("已下载")
            && Core.normalizeStatusFilter(Core.FILTER_HAS_SUB) == Core.FILTER_ALL
            && Core.normalizeStatusFilter(99) == Core.FILTER_ALL
            && Core.normalizeStatusFilter(-1) == Core.FILTER_ALL
            && Core.normalizeStatusFilter(Core.FILTER_DOWNLOADED) == Core.FILTER_DOWNLOADED
            && Core.normalizeStatusFilter(Core.FILTER_UNPLAYED) == Core.FILTER_UNPLAYED,
            "v0.32 status chips five, removed filter normalised to all");
        // v0.32: clear-downloads plan — only cloud+downloaded eligible;
        // cloud-not-downloaded / local-only / sample are skipped, entry kept
        check(Core.canClearDownload(a3) && !Core.canClearDownload(a1)
            && !Core.canClearDownload(a2) && !Core.canClearDownload(sample)
            && !Core.canClearDownload(null), "v0.32 canClearDownload eligibility");
        Map<String, Long> mediaBytes = new java.util.HashMap<>();
        mediaBytes.put("a3", 1048576L);
        Core.ClearPlan dlPlan = Core.planClearDownloads(scope,
            new java.util.HashSet<>(java.util.Arrays.asList("a1", "a2", "a3", "sample")),
            mediaBytes, "a3");
        check(dlPlan.count == 1 && dlPlan.skippedCount == 3
            && dlPlan.bytes == 1048576L && dlPlan.includesCurrent
            && dlPlan.targets.get(0) == a3, "v0.32 clear-downloads plan summary");
        check(Core.planClearDownloads(scope, new java.util.HashSet<>(), null, "").count == 0
            && Core.planClearDownloads(null, sel, null, "").count == 0,
            "v0.32 clear-downloads plan empty");
        // v0.32: clear-subtitles plan — only entries with saved subtitles;
        // no-subtitle / sample skipped, current flagged, bytes summed
        Map<String, Long> subBytes = new java.util.HashMap<>();
        subBytes.put("a1", 2048L); subBytes.put("a3", 4096L);
        Core.ClearPlan subPlan = Core.planClearSubtitles(scope,
            new java.util.HashSet<>(java.util.Arrays.asList("a1", "a2", "a3", "sample")),
            new java.util.HashSet<>(java.util.Arrays.asList("a1", "a3", "sample")),
            subBytes, "a1");
        check(subPlan.count == 2 && subPlan.skippedCount == 2
            && subPlan.bytes == 6144L && subPlan.includesCurrent,
            "v0.32 clear-subtitles plan summary");
        check(Core.planClearSubtitles(scope, sel, null, null, "").count == 0
            && Core.planClearSubtitles(null, sel, new java.util.HashSet<>(), null, "").count == 0,
            "v0.32 clear-subtitles plan empty/no-subtitle-set");

        // v0.10: fast retrieval in a huge category (1094-item scale)
        List<Core.Item> big = new java.util.ArrayList<>();
        String[] kinds = {"dg", "pb", "rv"};
        for (int n = 1; n <= 365; n++) for (String k : kinds) {
            Core.Item it = new Core.Item();
            it.id = "ep" + n + k;
            it.title = String.format("englishpod_%04d%s", n, k);
            it.group = "Englishpod365"; it.source = "百度网盘";
            it.cloudPath = "/ep/" + it.title + ".mp3"; it.downloaded = false;
            // (downloaded defaults true on Item; cloud entries start undownloaded)
            big.add(it);
        }
        Core.Item extra = new Core.Item();
        extra.id = "ep1170dg"; extra.title = "englishpod_1170dg";
        extra.group = "Englishpod365"; extra.source = "百度网盘"; extra.downloaded = false;
        big.add(extra); // 365*3 + 1 = 1096, near the user's 1094
        check(big.size() == 1096, "big category fixture size");
        check(Core.itemNumber("englishpod_0169dg") == 169
            && Core.itemNumber("englishpod_B0001pr") == 1
            && Core.itemNumber("no digits here") == -1
            && Core.itemNumber(null) == -1, "item number extraction");
        check(Core.searchTokens(" 170　DG ").size() == 2
            && Core.searchTokens("").isEmpty() && Core.searchTokens(null).isEmpty(),
            "search tokens split incl full-width space");
        // pure number: exact episode first, 1170 after
        List<Core.Item> r170 = Core.searchItems(big, "170");
        check(r170.size() == 4 && r170.get(0).title.equals("englishpod_0170dg")
            && r170.get(1).title.equals("englishpod_0170pb")
            && r170.get(2).title.equals("englishpod_0170rv")
            && r170.get(3).title.equals("englishpod_1170dg"),
            "search 170 exact number ranked first");
        check(Core.searchItems(big, "0170").size() == 3
            && Core.searchItems(big, "170dg").size() == 2
            && Core.searchItems(big, "170dg").get(0).title.equals("englishpod_0170dg"),
            "search 0170 / 170dg fragments");
        check(Core.searchItems(big, "170 dg").size() == 2
            && Core.searchItems(big, "170 dg").get(0).id.equals("ep170dg")
            && Core.searchItems(big, "170 zz").isEmpty()
            && Core.searchItems(big, "DG").size() == 366,
            "search multi-keyword AND, case-insensitive");
        check(Core.searchItems(big, "englishpod365").size() == 1096
            && Core.searchItems(big, "").size() == 1096,
            "search category text / blank returns all");
        // status filters
        big.get(0).playCount = 2; big.get(1).favorite = true;
        big.get(2).downloaded = true; big.get(2).subEnPath = "/ep/x.srt";
        check(Core.filterByStatus(big, Core.FILTER_PLAYED, null).size() == 1
            && Core.filterByStatus(big, Core.FILTER_UNPLAYED, null).size() == 1095
            && Core.filterByStatus(big, Core.FILTER_FAVORITE, null).size() == 1
            && Core.filterByStatus(big, Core.FILTER_DOWNLOADED, null).size() == 1
            && Core.filterByStatus(big, Core.FILTER_ALL, null).size() == 1096,
            "status filters played/unplayed/favorite/downloaded");
        java.util.Set<String> subIds = new java.util.HashSet<>(
            java.util.Arrays.asList("ep1dg", "ep2dg"));
        check(Core.filterByStatus(big, Core.FILTER_HAS_SUB, subIds).size() == 3,
            "has-subtitle filter: saved files + paired cloud subtitle");
        // suffix extraction / common suffixes / suffix filter
        check(Core.titleSuffix("englishpod_0169dg").equals("dg")
            && Core.titleSuffix("englishpod_B0001pr.mp3").equals("pr")
            && Core.titleSuffix("EnglishPod 0001").isEmpty()
            && Core.titleSuffix("just words").isEmpty()
            && Core.titleSuffix(null).isEmpty(), "title suffix extraction");
        List<String> suffixes = Core.commonSuffixes(big, 5, 6);
        check(suffixes.size() == 3 && suffixes.get(0).equals("dg")
            && Core.filterBySuffix(big, "pb").size() == 365
            && Core.filterBySuffix(big, "").size() == 1096
            && Core.filterBySuffix(big, "zz").isEmpty(),
            "common suffixes + suffix filter at scale");


        // ---- v0.11 markdown parsing (AI 解析/翻译 replies) ----
        // sample mirrors the user's screenshot structure
        String mdSample = "### 1. 译文\n"
            + "> 纽约的交通令人难以置信。\n"
            + "> （或）纽约的交通简直不可思议。\n\n"
            + "---\n\n"
            + "### 2. 结构拆解\n\n"
            + "| 成分 | 词类 | 作用 | 说明 |\n"
            + "|---|---|---|---|\n"
            + "| **The traffic** | 名词短语（主语） | 指代特定的交通状况 | “traffic”为不可数名词 |\n"
            + "| **in New York** | 介词短语（地点状语） | 说明交通发生的地点 | “in” + 专有名词 |\n"
            + "| **is** | 系动词 | 连接主语与表语 | “be”的现在时 |\n\n"
            + "整体结构：**主语 + 地点状语 + 系动词 + 表语**。\n\n"
            + "---\n\n"
            + "### 3. 重点词组 & 语法点\n\n"
            + "1. **the traffic** 指特定的交通\n"
            + "2. `unbelievable` 由 un- + believable 构成\n"
            + "- 连读提示：traffic in 连读\n";
        List<Core.MdBlock> blocks = Core.parseMarkdown(mdSample);
        check(blocks.size() == 11
            && blocks.get(0).type == Core.MD_HEADING && blocks.get(0).level == 3
            && blocks.get(0).text.equals("1. 译文")
            && blocks.get(1).type == Core.MD_QUOTE
            && blocks.get(1).text.contains("令人难以置信") && blocks.get(1).text.contains("不可思议")
            && blocks.get(2).type == Core.MD_HR
            && blocks.get(3).type == Core.MD_HEADING
            && blocks.get(4).type == Core.MD_TABLE && blocks.get(4).rows.size() == 4
            && blocks.get(4).rows.get(0).size() == 4
            && blocks.get(4).rows.get(0).get(0).equals("成分")
            && blocks.get(4).rows.get(1).get(0).equals("**The traffic**")
            && blocks.get(5).type == Core.MD_PARA
            && blocks.get(6).type == Core.MD_HR
            && blocks.get(7).type == Core.MD_HEADING
            && blocks.get(8).type == Core.MD_OL && blocks.get(8).marker.equals("1")
            && blocks.get(9).type == Core.MD_OL && blocks.get(9).marker.equals("2")
            && blocks.get(10).type == Core.MD_UL,
            "markdown screenshot sample: heading/quote/hr/table/para/ol/ul blocks");
        String plain = Core.markdownPlainText(mdSample);
        check(!plain.contains("###") && !plain.contains("**") && !plain.contains("`")
            && plain.contains("The traffic") && plain.contains("纽约的交通令人难以置信"),
            "markdown plain text strips symbols, keeps content");
        // inline styles
        List<Core.MdRun> runs = Core.parseInline("**主语** + *地点* + `code` + [链接](https://x.y) + ~~删~~");
        check(runs.size() == 9 && runs.get(0).bold && runs.get(0).text.equals("主语")
            && runs.get(2).italic && runs.get(4).code && runs.get(4).text.equals("code")
            && runs.get(6).link.equals("https://x.y") && runs.get(6).text.equals("链接")
            && runs.get(8).strike,
            "markdown inline bold/italic/code/link/strike");
        check(Core.parseInline("***both***").get(0).bold
            && Core.parseInline("***both***").get(0).italic
            && Core.parseInline("__b__").get(0).bold
            && Core.parseInline("englishpod_0002dg 文件").size() == 1
            && Core.parseInline("a_b_c").size() == 1,
            "markdown bold-italic, __bold__, snake_case untouched");
        // tolerance: unclosed markers / missing table separator / code fence
        check(Core.markdownPlainText("**未闭合的加粗").contains("未闭合的加粗")
            && Core.markdownPlainText("普通 * 星号").contains("星号")
            && Core.parseMarkdown("| a | b |\n| 1 | 2 |\n").get(0).type == Core.MD_TABLE
            && Core.parseMarkdown("```\ncode **x**\n").get(0).type == Core.MD_CODE
            && Core.parseMarkdown(null).isEmpty()
            && Core.parseMarkdown("").isEmpty()
            && Core.parseMarkdown("# 一级\n###### 六级\n").get(1).level == 6,
            "markdown tolerance: unclosed/no-sep-table/fence/null");
        check(Core.parseMarkdown("- a\n  - nested\n* b\n").size() == 3
            && Core.parseMarkdown("- a\n  - nested\n").get(1).level == 1
            && Core.parseMarkdown("第一行\n第二行\n\n新段落").size() == 2,
            "markdown nested list indent + paragraph merge");
        check(Core.parseMarkdown("| a | b |\n|---|---|\n| 1 |\n| 1 | 2 | 3 |\n")
                .get(0).rows.get(1).size() == 2
            && Core.parseMarkdown("| a | b |\n|---|---|\n| 1 | 2 | 3 |\n")
                .get(0).rows.get(1).get(1).equals("2 | 3"),
            "markdown table short/long rows normalised");

        // v0.12 provider presets + key prefix hints
        String[] sf = Core.aiPreset(Core.PRESET_SILICONFLOW);
        check(sf != null && sf[0].equals("https://api.siliconflow.cn/v1")
            && sf[1].equals("FunAudioLLM/SenseVoiceSmall") && sf[2].equals("Qwen/Qwen3-8B"),
            "siliconflow preset fill");
        String[] gq = Core.aiPreset(Core.PRESET_GROQ);
        check(gq != null && gq[0].equals("https://api.groq.com/openai/v1")
            && gq[1].equals("whisper-large-v3-turbo") && gq[2].equals("openai/gpt-oss-120b")
            && Core.aiPreset("nope") == null, "groq preset fill");
        check(Core.keyMismatchHint(Core.PRESET_SILICONFLOW, "gsk_abc").contains("sk-")
            && Core.keyMismatchHint(Core.PRESET_SILICONFLOW, "sk-abc").isEmpty()
            && Core.keyMismatchHint(Core.PRESET_SILICONFLOW, "").contains("sk-")
            && Core.keyMismatchHint(Core.PRESET_GROQ, "sk-abc").contains("gsk_")
            && Core.keyMismatchHint(Core.PRESET_GROQ, "gsk_abc").isEmpty(),
            "key prefix mismatch hints");
        check(Core.PRESET_SILICONFLOW.equals(Core.presetIdForBase(Core.SILICONFLOW_BASE))
            && Core.PRESET_GROQ.equals(Core.presetIdForBase(Core.GROQ_BASE))
            && Core.presetIdForBase("https://api.openai.com/v1").isEmpty(),
            "preset id from base url");
        check(Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout").contains("硅基流动")
            && Core.aiNetworkErrorMessage(Core.SILICONFLOW_BASE, "timeout").contains("检查手机网络")
            && Core.aiErrorMessage(401, "", Core.SILICONFLOW_BASE).contains("sk-")
            && Core.aiErrorMessage(401, "", Core.GROQ_BASE).contains("gsk_")
            && Core.aiTestResultMessage(200, Core.SILICONFLOW_BASE).contains("连接成功")
            && Core.aiTestResultMessage(401, Core.SILICONFLOW_BASE).contains("不匹配")
            && Core.aiTestResultMessage(404, Core.GROQ_BASE).contains("404"),
            "provider-aware network/auth/test messages");

        // v0.12 SenseVoice tag cleanup + sentence splitting
        check(Core.cleanTranscriptionText("<|en|><|Speech|> Hello world . <|withitn|> How are you ?")
                .equals("Hello world. How are you?"),
            "sensevoice tag cleanup");
        List<String> sents = Core.splitSentences(
            "Mr. Smith paid 3.5 dollars. Really?! Yes! It is e.g. fine. Trailing words");
        check(sents.size() == 5 && sents.get(0).equals("Mr. Smith paid 3.5 dollars.")
            && sents.get(1).equals("Really?!") && sents.get(3).contains("e.g. fine.")
            && sents.get(4).equals("Trailing words"), "sentence split abbrev/decimal/enders");
        check(Core.splitSentences("你好。世界！").size() == 2
            && Core.splitSentences("").isEmpty() && Core.splitSentences(null).isEmpty(),
            "sentence split cjk/empty");

        // v0.12 timestamp-less transcription fallback (proportional estimate)
        String textOnly = "{\"text\":\"<|en|> Hello world. This is a much longer second sentence here. See you later!\"}";
        Core.TranscriptionResult est = Core.parseTranscriptionResult(textOnly, 30000);
        check(est.estimatedTimeline && est.cues.size() == 3
            && est.cues.get(0).startMs == 0 && est.cues.get(2).endMs == 30000
            && est.cues.get(1).endMs - est.cues.get(1).startMs
                > est.cues.get(0).endMs - est.cues.get(0).startMs
            && !est.cues.get(0).text.contains("<|"), "text-only fallback proportional timeline");
        Core.TranscriptionResult estUnknown = Core.parseTranscriptionResult(textOnly, 0);
        check(estUnknown.estimatedTimeline && estUnknown.cues.size() == 3
            && estUnknown.cues.get(2).endMs == 12000, "text-only fallback unknown duration 4s each");
        Core.TranscriptionResult withDur = Core.parseTranscriptionResult(
            "{\"text\":\"One sentence here. Two sentences there.\",\"duration\":20.0}", 0);
        check(withDur.cues.size() == 2 && withDur.cues.get(1).endMs == 20000,
            "text-only fallback uses response duration");
        Core.TranscriptionResult seg = Core.parseTranscriptionResult(verbose, 99999);
        check(!seg.estimatedTimeline && seg.cues.size() == 2 && seg.cues.get(1).startMs == 2000,
            "segments path unchanged (groq regression)");

        // v0.15 one-sentence-per-cue segmentation
        Core.TranscriptionResult longSeg = Core.parseTranscriptionResult(
            "{\"segments\":[{\"start\":0,\"end\":12,\"text\":\"Hello everyone and welcome back. "
            + "Today we are going to talk about the traffic in New York. It is unbelievable!\"}]}", 0);
        check(longSeg.cues.size() == 3 && longSeg.cues.get(0).startMs == 0
            && longSeg.cues.get(2).endMs == 12000
            && longSeg.cues.get(0).endMs <= longSeg.cues.get(1).startMs
            && longSeg.cues.get(1).endMs <= longSeg.cues.get(2).startMs
            && longSeg.cues.get(1).text.startsWith("Today"),
            "v0.15 long segment split one sentence per cue, monotonic times");
        check(Core.splitSentences("Prof. Lee met J. K. Rowling at 3.5 percent... Really? Yes.")
                .size() == 3
            && Core.segmentText("Dr. Smith said e.g. this works. It costs 3.5 dollars.").size() == 2,
            "v0.15 abbrev/initial/decimal/ellipsis not split");
        String longSentence = "When we arrived at the station early in the morning, "
            + "we found that the train had already left, so we decided to take a bus "
            + "to the city center instead of waiting for the next one.";
        List<String> clausePieces = Core.splitLongSentence(longSentence, Core.SEG_MAX_WORDS);
        check(clausePieces.size() >= 2
            && clausePieces.stream().allMatch(p -> Core.wordCount(p) <= Core.SEG_MAX_WORDS + 4),
            "v0.15 over-long sentence clause split");
        List<String> mergedFrag = Core.segmentText(
            "The traffic is really bad today. Yeah. OK. Let us take the subway instead.");
        check(mergedFrag.size() == 2 && mergedFrag.get(0).endsWith("Yeah. OK."),
            "v0.15 fragment merge Yeah/OK");
        check(Core.segmentText("Hello world. How are you?").size() == 2,
            "v0.15 real short sentences stay separate");
        // duration-driven split: modest words but very long cue
        List<Core.Cue> slow = new java.util.ArrayList<>();
        slow.add(new Core.Cue(0, 24000,
            "This is a fairly long sentence that keeps going and going without stopping at all today"));
        Core.ResegmentResult slowR = Core.resegmentCues(slow);
        check(slowR.cues.size() >= 2 && slowR.cues.get(0).startMs == 0
            && slowR.cues.get(slowR.cues.size() - 1).endMs == 24000,
            "v0.15 duration-driven split covers original span");
        // resegment keeps translation on unsplit, clears on split, merges fragments
        List<Core.Cue> existing = new java.util.ArrayList<>();
        Core.Cue e1 = new Core.Cue(0, 3000, "Good morning everyone.");
        e1.translation = "大家早上好。";
        Core.Cue e2 = new Core.Cue(3000, 15000,
            "Today we will practice listening. We will listen to a short dialogue first. Then we will repeat it together.");
        e2.translation = "旧译文";
        Core.Cue e3 = new Core.Cue(15000, 16000, "Yeah.");
        e3.translation = "是啊。";
        existing.add(e1); existing.add(e2); existing.add(e3);
        Core.ResegmentResult rr = Core.resegmentCues(existing);
        check(rr.cues.size() == 4 && rr.cues.get(0).translation.equals("大家早上好。")
            && rr.cues.get(1).translation.isEmpty()
            && rr.cues.get(3).text.endsWith("Yeah.")
            && rr.clearedTranslations >= 1,
            "v0.15 resegment translation keep/clear + fragment cue merge");
        boolean mono = true;
        for (int i = 0; i + 1 < rr.cues.size(); i++)
            if (rr.cues.get(i).endMs > rr.cues.get(i + 1).startMs
                || rr.cues.get(i).endMs <= rr.cues.get(i).startMs) mono = false;
        check(mono, "v0.15 resegment times monotonic non-overlapping");
        // punctuation-less detection + word-count fallback
        String noPunct = "hello everyone welcome to english pod today we are going to learn "
            + "some useful expressions for traveling abroad and we will practice them together "
            + "with a short dialogue about booking a hotel room near the airport tonight";
        check(Core.needsPunctuation(noPunct)
            && !Core.needsPunctuation("Hello everyone. Welcome back. Today we learn English. "
                + "It is fun. Let us start now. Are you ready? Yes we are. Great job everyone.")
            && !Core.needsPunctuation("short text without punctuation"),
            "v0.15 needsPunctuation detection");
        List<String> fallback = Core.segmentText(noPunct);
        check(fallback.size() >= 2
            && fallback.stream().allMatch(p -> Core.wordCount(p) <= Core.SEG_MAX_WORDS + 4),
            "v0.15 no-punctuation word-count fallback split");
        // LLM punctuation parsing: tolerant + validation
        List<String> llm = Core.parsePunctuatedLines(
            "```\n1. Hello everyone, welcome to English Pod.\n"
            + "- Today we are going to learn some useful expressions.\n```",
            "hello everyone welcome to english pod today we are going to learn some useful expressions");
        check(llm.size() == 2 && llm.get(0).startsWith("Hello"), "v0.15 llm punctuation parse tolerant");
        check(Core.parsePunctuatedLines("这是一段中文总结，完全不是原文。", noPunct).isEmpty()
            && Core.parsePunctuatedLines(noPunct, noPunct).isEmpty()
            && Core.parsePunctuatedLines("", noPunct).isEmpty(),
            "v0.15 llm punctuation validation rejects summary/unbroken/empty");
        // map punctuated sentences onto original timeline
        List<Core.Cue> orig = new java.util.ArrayList<>();
        orig.add(new Core.Cue(1000, 11000, noPunct));
        List<Core.Cue> mapped = Core.mapSentencesToTimeline(
            java.util.Arrays.asList("Hello everyone, welcome to English Pod.",
                "Today we are going to learn some useful expressions for traveling abroad.",
                "We will practice them together with a short dialogue about booking a hotel room near the airport tonight."),
            orig);
        check(mapped.size() == 3 && mapped.get(0).startMs == 1000
            && mapped.get(2).endMs == 11000
            && mapped.get(0).endMs <= mapped.get(1).startMs
            && mapped.get(1).endMs <= mapped.get(2).startMs,
            "v0.15 map sentences to timeline monotonic");
        check(Core.chunkTextByWords(noPunct, 20).size() == 2
            && Core.SILICONFLOW_TRANSCRIBE_MODEL_PAID.equals("Qwen/Qwen3-ASR-1.7B"),
            "v0.15 chunking + paid model constant");


        // v0.16 translation alignment validation / clear / provider model options
        String wholeZh = "你好，丹尼尔，我是丹尼尔。我怎么帮你？丹尼尔，朱莉，你好，朱莉，"
            + "你今天怎么样？实际上我今天感觉很不舒服。哦，听到这个我很难过，怎么了？"
            + "我想我可能得了流感，我有头痛、喉咙痛、流鼻涕，还有轻微发烧。";
        check(Core.translationLooksMisaligned("Hello, Daniel speaking.", wholeZh)
            && Core.translationLooksMisaligned("How may I help you?", wholeZh)
            && !Core.translationLooksMisaligned("Hello, Daniel speaking.", "你好，我是丹尼尔。")
            && !Core.translationLooksMisaligned(
                "I think I might have the flu because I have a headache and a sore throat today.",
                "我想我可能得了流感，因为我今天头痛，喉咙也痛。"),
            "v0.16 misaligned whole-paragraph translation detected, normal kept");
        List<Core.Cue> dc = new java.util.ArrayList<>();
        dc.add(new Core.Cue(0, 2000, "Hello, Daniel speaking."));
        dc.add(new Core.Cue(2000, 4000, "How may I help you?"));
        dc.add(new Core.Cue(4000, 6000, "Hi Julie, how are you today?"));
        List<Integer> dall = java.util.Arrays.asList(0, 1, 2);
        Map<Integer, String> dupReply = new java.util.LinkedHashMap<>();
        dupReply.put(1, wholeZh); dupReply.put(2, wholeZh); dupReply.put(3, wholeZh);
        check(Core.validateBatchTranslations(dc, dupReply, dall).isEmpty()
            && Core.applyNumberedTranslations(dc, dupReply, dall) == 0
            && Core.stillMissing(dc, dall).size() == 3,
            "v0.16 repeated whole-paragraph batch rejected, stays missing for single retry");
        Map<Integer, String> goodReply = Core.parseNumberedLines(
            "1. 你好，我是丹尼尔。\n2. 我怎么帮你？\n3. 你好朱莉，你今天怎么样？");
        check(Core.applyNumberedTranslations(dc, goodReply, dall) == 3
            && dc.get(1).translation.equals("我怎么帮你？"),
            "v0.16 aligned numbered batch applied per sentence");
        check(Core.parseNumberedLines(wholeZh).isEmpty(),
            "v0.16 unnumbered whole-paragraph reply parses to nothing (single fallback)");
        check(!Core.applySingleTranslation(dc, 0, wholeZh, true)
            && dc.get(0).translation.equals("你好，我是丹尼尔。")
            && Core.applySingleTranslation(dc, 0, "你好，我是丹尼尔在说话。", true)
            && dc.get(0).translation.contains("在说话")
            && !Core.applySingleTranslation(dc, 0, "不许覆盖。", false),
            "v0.16 single re-translate validated, force overwrites, non-force keeps");
        int cleared = Core.clearTranslations(dc);
        check(cleared == 3 && dc.get(0).translation.isEmpty()
            && dc.get(0).text.equals("Hello, Daniel speaking.") && dc.get(2).startMs == 4000
            && Core.clearTranslations(dc) == 0 && Core.clearTranslations(null) == 0,
            "v0.16 clear translations keeps english and times");
        // one long zh cue spanning everything must not repeat under every en cue
        List<Core.Cue> en2 = Core.parseSubtitles(
            "1\n00:00:00,000 --> 00:00:02,000\nHello.\n\n"
            + "2\n00:00:02,000 --> 00:00:04,000\nHow are you?\n\n"
            + "3\n00:00:04,000 --> 00:00:06,000\nI am fine.\n");
        List<Core.Cue> zhLong = Core.parseSubtitles(
            "1\n00:00:00,000 --> 00:00:06,000\n" + wholeZh + "\n");
        check(Core.alignTranslations(en2, zhLong) == 1
            && en2.get(1).translation.isEmpty() && en2.get(2).translation.isEmpty(),
            "v0.16 align translations one-to-one, no whole-paragraph repeat");
        check(Core.providerTranscribeModels(Core.PRESET_SILICONFLOW).length == 2
            && Core.providerTranscribeModels(Core.PRESET_SILICONFLOW)[0].equals("FunAudioLLM/SenseVoiceSmall")
            && Core.providerChatModels(Core.PRESET_SILICONFLOW)[0].equals("tencent/Hunyuan-MT-7B")
            && Core.providerChatModels(Core.PRESET_SILICONFLOW)[2].equals("THUDM/GLM-4-9B-0414")
            && Core.providerTranscribeModels(Core.PRESET_GROQ)[0].equals("whisper-large-v3-turbo")
            && Core.providerTranscribeModels(Core.PRESET_GROQ)[1].equals("whisper-large-v3")
            && Core.providerChatModels(Core.PRESET_GROQ)[0].equals("openai/gpt-oss-120b")
            && Core.providerChatModels(Core.PRESET_GROQ)[1].equals("openai/gpt-oss-20b")
            && Core.providerTranscribeModels("").length == 0
            && Core.providerChatModels("custom").length == 0
            && Core.providerTranscribeModels(
                Core.presetIdForBase("https://api.groq.com/openai/v1"))[0].startsWith("whisper"),
            "v0.16 provider model options separated, unknown hides choices");
        check(Core.batchTranslateSystem().contains("绝不要在每一行重复整段")
            && Core.singleTranslateSystem().contains("只把用户给的这一句"),
            "v0.16 translate prompts forbid whole-paragraph repeats");

        // v0.17 per-provider AI config slots: seamless switching, no Key crossing
        java.util.Map<String, String> slots = new java.util.HashMap<>();
        slots.put("ai_base", Core.SILICONFLOW_BASE);
        slots.put("ai_key", "sk-sfkey");
        slots.put("ai_model", Core.SILICONFLOW_TRANSCRIBE_MODEL_PAID);
        slots.put("ai_chat_model", Core.SILICONFLOW_CHAT_MODEL_ALT);
        check(Core.PRESET_SILICONFLOW.equals(Core.migrateAiSlots(slots))
            && "sk-sfkey".equals(Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[1])
            && Core.SILICONFLOW_TRANSCRIBE_MODEL_PAID.equals(
                Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[2])
            && "sk-sfkey".equals(slots.get("ai_key"))
            && !Core.aiProviderConfigured(slots, Core.PRESET_GROQ)
            && Core.loadAiSlot(slots, Core.PRESET_GROQ)[1].isEmpty()
            && Core.GROQ_BASE.equals(Core.loadAiSlot(slots, Core.PRESET_GROQ)[0]),
            "v0.17 migration classifies legacy siliconflow config, groq slot empty no key leak");
        // fill Groq slot, activate it, then switch back: each keeps its own key/models
        Core.activateAiSlot(slots, Core.PRESET_GROQ, new String[]{Core.GROQ_BASE,
            "gsk_groqkey", Core.GROQ_TRANSCRIBE_MODEL_ALT, Core.GROQ_CHAT_MODEL_ALT});
        check(Core.PRESET_GROQ.equals(Core.activeAiProvider(slots))
            && "gsk_groqkey".equals(slots.get("ai_key"))
            && Core.GROQ_BASE.equals(slots.get("ai_base"))
            && "sk-sfkey".equals(Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[1])
            && Core.SILICONFLOW_CHAT_MODEL_ALT.equals(
                Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[3]),
            "v0.17 activating groq mirrors legacy keys, siliconflow slot retained");
        Core.activateAiSlot(slots, Core.PRESET_SILICONFLOW,
            Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW));
        check(Core.PRESET_SILICONFLOW.equals(Core.activeAiProvider(slots))
            && "sk-sfkey".equals(slots.get("ai_key"))
            && "gsk_groqkey".equals(Core.loadAiSlot(slots, Core.PRESET_GROQ)[1])
            && Core.GROQ_TRANSCRIBE_MODEL_ALT.equals(
                Core.loadAiSlot(slots, Core.PRESET_GROQ)[2]),
            "v0.17 switching back restores siliconflow, groq slot retained");
        check(Core.PRESET_SILICONFLOW.equals(Core.migrateAiSlots(slots))
            && "gsk_groqkey".equals(Core.loadAiSlot(slots, Core.PRESET_GROQ)[1]),
            "v0.17 migration idempotent after slots exist");
        java.util.Map<String, String> legacyGroq = new java.util.HashMap<>();
        legacyGroq.put("ai_base", Core.GROQ_BASE);
        legacyGroq.put("ai_key", "gsk_old");
        legacyGroq.put("ai_model", Core.GROQ_TRANSCRIBE_MODEL);
        legacyGroq.put("ai_chat_model", Core.GROQ_CHAT_MODEL);
        java.util.Map<String, String> legacyCustom = new java.util.HashMap<>();
        legacyCustom.put("ai_base", "https://api.openai.com/v1");
        legacyCustom.put("ai_key", "sk-openai");
        legacyCustom.put("ai_model", "whisper-1");
        legacyCustom.put("ai_chat_model", "gpt-4o-mini");
        check(Core.PRESET_GROQ.equals(Core.migrateAiSlots(legacyGroq))
            && "gsk_old".equals(Core.loadAiSlot(legacyGroq, Core.PRESET_GROQ)[1])
            && Core.PRESET_SILICONFLOW.equals(Core.providerIdForConfig("", "sk-x"))
            && Core.PRESET_GROQ.equals(Core.providerIdForConfig("", "gsk_x"))
            && Core.PRESET_CUSTOM.equals(Core.providerIdForConfig("https://x.example/v1", ""))
            && Core.PRESET_GROQ.equals(Core.providerIdForConfig(Core.GROQ_BASE, "sk-wrong")),
            "v0.17 migration by domain, key-prefix fallback, domain wins over prefix");
        check(Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout", slots).contains("另一家")
            && Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout", slots).contains("硅基流动")
            && !Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout",
                new java.util.HashMap<>()).contains("另一家"),
            "v0.17 network failure hints configured other provider only");

        // v0.18 Bailian preset / domain recognition / model options
        String[] bl = Core.aiPreset(Core.PRESET_BAILIAN);
        check(bl != null && Core.BAILIAN_BASE.equals(bl[0])
            && "qwen-audio-3.1-asr-flash".equals(bl[1]) && "qwen-flash".equals(bl[2])
            && "阿里云百炼".equals(Core.providerDisplayName(Core.PRESET_BAILIAN))
            && Core.isBailianBase("https://dashscope.aliyuncs.com/compatible-mode/v1")
            && Core.isBailianBase("https://ws-1.cn-beijing.maas.aliyuncs.com/compatible-mode/v1")
            && !Core.isBailianBase(Core.SILICONFLOW_BASE)
            && Core.PRESET_BAILIAN.equals(Core.presetIdForBase(Core.BAILIAN_BASE))
            && Core.providerTranscribeModels(Core.PRESET_BAILIAN)[1].equals("qwen3-asr-flash")
            && Core.providerChatModels(Core.PRESET_BAILIAN)[1].equals("qwen-turbo"),
            "v0.18 bailian preset, domains, model options");
        check(Core.keyMismatchHint(Core.PRESET_BAILIAN, "sk-abc").isEmpty()
            && Core.keyMismatchHint(Core.PRESET_BAILIAN, "gsk_abc").contains("sk-")
            && Core.keyMismatchHint(Core.PRESET_BAILIAN, "sk-sp-abc").contains("订阅套餐")
            && Core.keyMismatchHint(Core.PRESET_BAILIAN, "sk-ws-abc").contains("订阅套餐")
            && Core.keyMismatchHint(Core.PRESET_BAILIAN, "").contains("华北2"),
            "v0.18 bailian key hints incl subscription-key warning");
        // domain wins over sk- prefix (bailian, not siliconflow); bare sk- stays SF
        check(Core.PRESET_BAILIAN.equals(Core.providerIdForConfig(Core.BAILIAN_BASE, "sk-x"))
            && Core.PRESET_SILICONFLOW.equals(Core.providerIdForConfig("", "sk-x")),
            "v0.18 provider classify: bailian domain beats sk- fallback");
        // three slots keep their own keys across switches
        Core.activateAiSlot(slots, Core.PRESET_BAILIAN, new String[]{Core.BAILIAN_BASE,
            "sk-bailiankey", Core.BAILIAN_TRANSCRIBE_MODEL, Core.BAILIAN_CHAT_MODEL});
        check(Core.PRESET_BAILIAN.equals(Core.activeAiProvider(slots))
            && "sk-bailiankey".equals(slots.get("ai_key"))
            && "sk-sfkey".equals(Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[1])
            && "gsk_groqkey".equals(Core.loadAiSlot(slots, Core.PRESET_GROQ)[1]),
            "v0.18 activating bailian retains siliconflow+groq slots");
        Core.activateAiSlot(slots, Core.PRESET_SILICONFLOW,
            Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW));
        check("sk-bailiankey".equals(Core.loadAiSlot(slots, Core.PRESET_BAILIAN)[1])
            && Core.BAILIAN_CHAT_MODEL.equals(
                Core.loadAiSlot(slots, Core.PRESET_BAILIAN)[3])
            && Core.configuredOtherProviders(Core.PRESET_SILICONFLOW, slots).size() == 2,
            "v0.18 switching away retains bailian slot, two others configured");
        check(Core.aiNetworkErrorMessage(Core.BAILIAN_BASE, "timeout").contains("阿里云百炼")
            && Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout", slots)
                .contains("其他已配置服务商")
            && Core.aiNetworkErrorMessage(Core.GROQ_BASE, "timeout", slots).contains("阿里云百炼")
            && Core.aiErrorMessage(401, "", Core.BAILIAN_BASE).contains("华北2")
            && Core.aiErrorMessage(400, "model not found", Core.BAILIAN_BASE)
                .contains("qwen-audio-3.1-asr-flash")
            && Core.aiErrorMessage(404, "", Core.BAILIAN_BASE).contains(Core.BAILIAN_BASE)
            && Core.aiTestResultMessage(403, Core.BAILIAN_BASE).contains("sk-"),
            "v0.18 bailian network/error/test messages, multi-provider hint");
        check(Core.aiErrorMessage(403,
                "{\"code\":\"AllocationQuota.FreeTierOnly\"}", Core.BAILIAN_BASE)
                .contains("免费额度已用完")
            && Core.aiErrorIsFatal("免费额度已用完（HTTP 403）")
            && Core.aiErrorIsFatal("HTTP 401") && !Core.aiErrorIsFatal("HTTP 429"),
            "v0.18 bailian free-tier exhaustion message + fatal classification");

        // v0.18 Bailian ASR request construction
        check("mp3".equals(Core.audioFormatForName("Lesson 01.MP3"))
            && "m4a".equals(Core.audioFormatForName("a.m4a"))
            && "mp3".equals(Core.audioFormatForName("noext"))
            && "audio/mpeg".equals(Core.mimeForFormat("mp3"))
            && "audio/mp4".equals(Core.mimeForFormat("m4a"))
            && "audio/wav".equals(Core.mimeForFormat("wav")),
            "v0.18 bailian audio format/mime mapping");
        String asrReq = Core.bailianAsrRequestJson(Core.BAILIAN_TRANSCRIBE_MODEL, "QUJD", "mp3");
        check(asrReq.contains("\"model\":\"qwen-audio-3.1-asr-flash\"")
            && asrReq.contains("data:audio/mpeg;base64,QUJD")
            && asrReq.contains("\"format\":\"mp3\"")
            && asrReq.contains("\"language_hints\":[\"en\"]")
            && Core.bailianChatAsrRequestJson(Core.BAILIAN_TRANSCRIBE_MODEL_ALT, "QUJD", "wav")
                .contains("\"asr_options\":{\"language\":\"en\"}"),
            "v0.18 bailian ASR request JSON (data URI/format/language_hints)");

        // v0.18 Bailian SSE parsing: partial events superseded by sentence_end
        String sse = "data:{\"output\":{\"sentence\":{\"sentence_id\":1,\"begin_time\":0,"
            + "\"end_time\":900,\"text\":\"Hello\",\"sentence_end\":false}}}\n\n"
            + "data:{\"output\":{\"sentence\":{\"sentence_id\":1,\"begin_time\":0,"
            + "\"end_time\":1800,\"text\":\"Hello world.\",\"sentence_end\":true,"
            + "\"words\":[{\"begin_time\":0,\"end_time\":800,\"text\":\"Hello\"}]}}}\n\n"
            + "data:{\"output\":{\"sentence\":{\"sentence_id\":2,\"begin_time\":2000,"
            + "\"end_time\":3400,\"text\":\"How are you?\",\"sentence_end\":true}}}\n\n"
            + "data:[DONE]\n";
        Core.TranscriptionResult sseR = Core.parseBailianAsrSse(sse, 4000);
        check(sseR.cues.size() == 2 && sseR.cues.get(0).startMs == 0
            && sseR.cues.get(0).endMs == 1800
            && sseR.cues.get(0).text.equals("Hello world.")
            && sseR.cues.get(1).startMs == 1800 && sseR.cues.get(1).endMs == 3400
            && !sseR.estimatedTimeline && !sseR.needsPunctuation
            && sseR.rawText.equals("Hello world. How are you?"),
            "v0.18 bailian SSE sentence_end dedup, ms mapping, words ignored");
        String sseNoEnd = "data:{\"output\":{\"sentence\":{\"sentence_id\":1,"
            + "\"begin_time\":100,\"end_time\":500,\"text\":\"Hi\",\"sentence_end\":false}}}\n"
            + "data:{\"output\":{\"sentence\":{\"sentence_id\":1,\"begin_time\":100,"
            + "\"end_time\":1200,\"text\":\"Hi there.\",\"sentence_end\":false}}}\n";
        Core.TranscriptionResult noEndR = Core.parseBailianAsrSse(sseNoEnd, 2000);
        check(noEndR.cues.size() == 1 && noEndR.cues.get(0).endMs == 1200
            && noEndR.cues.get(0).text.equals("Hi there."),
            "v0.18 bailian SSE without sentence_end keeps last event per id");
        String sseText = "data:{\"output\":{\"text\":\"Hello world. How are you today?\"}}\n";
        Core.TranscriptionResult textR = Core.parseBailianAsrSse(sseText, 6000);
        check(textR.cues.size() == 2 && textR.estimatedTimeline
            && textR.cues.get(1).endMs == 6000,
            "v0.18 bailian text-only response degrades to estimated timeline");
        String nonStream = "{\"output\":{\"sentences\":["
            + "{\"sentence_id\":1,\"begin_time\":0,\"end_time\":1500,\"text\":\"Good morning.\"},"
            + "{\"sentence_id\":2,\"begin_time\":1600,\"end_time\":3000,\"text\":\"Nice day.\"}],"
            + "\"text\":\"Good morning. Nice day.\"}}";
        Core.TranscriptionResult nsR = Core.parseBailianAsrJson(nonStream, 3000);
        check(nsR.cues.size() == 2 && nsR.cues.get(1).startMs == 1500
            && !nsR.estimatedTimeline,
            "v0.18 bailian non-streaming output.sentences[] parse");
        String lastOnly = "{\"output\":{\"sentence\":{\"sentence_id\":3,\"begin_time\":8000,"
            + "\"end_time\":9500,\"text\":\"See you later.\",\"sentence_end\":true},"
            + "\"text\":\"Hello world. How are you today? See you later.\"}}";
        Core.TranscriptionResult lastR = Core.parseBailianAsrJson(lastOnly, 10000);
        check(lastR.cues.size() == 3 && lastR.estimatedTimeline
            && lastR.cues.get(0).text.equals("Hello world."),
            "v0.18 bailian last-sentence-only reply estimates from full text");

        // v0.18 translate concurrency/backoff pure logic
        check(Core.TRANSLATE_BATCH == 15 && Core.translateConcurrency(10, false) == 3
            && Core.translateConcurrency(2, false) == 2
            && Core.translateConcurrency(10, true) == 1
            && Core.translateConcurrency(0, false) == 0
            && Core.translateBackoffMs(0) == 2000 && Core.translateBackoffMs(1) == 5000
            && Core.translateBackoffMs(2) == 10000 && Core.translateBackoffMs(9) == 10000,
            "v0.18 translate batch/concurrency/backoff plan");


        // v0.18 Zhipu GLM slot / Hunyuan-MT / free-nature labels
        String[] zp = Core.aiPreset(Core.PRESET_ZHIPU);
        check(zp != null && Core.ZHIPU_BASE.equals(zp[0])
            && "glm-asr-2512".equals(zp[1]) && "glm-4.7-flash".equals(zp[2])
            && "智谱GLM".equals(Core.providerDisplayName(Core.PRESET_ZHIPU))
            && Core.isZhipuBase("https://open.bigmodel.cn/api/paas/v4")
            && Core.PRESET_ZHIPU.equals(Core.presetIdForBase(Core.ZHIPU_BASE))
            && Core.providerChatModels(Core.PRESET_ZHIPU)[0].equals("glm-4.7-flash")
            && Core.providerChatModels(Core.PRESET_ZHIPU)[1].equals("glm-4-flash-250414")
            && Core.providerTranscribeModels(Core.PRESET_ZHIPU).length == 1
            && Core.providerTranscribeModels(Core.PRESET_ZHIPU)[0].equals("glm-asr-2512")
            && Core.ZHIPU_ASR_MAX_MS == 30000,
            "v0.18 zhipu preset, domain, model options (paid 30s ASR)");
        check(Core.providerChatModels(Core.PRESET_SILICONFLOW).length == 3
            && "tencent/Hunyuan-MT-7B".equals(Core.SILICONFLOW_CHAT_MODEL_TRANSLATE)
            && Core.providerTranscribeModels(Core.PRESET_SILICONFLOW)[0]
                .equals("FunAudioLLM/SenseVoiceSmall"),
            "v0.18 siliconflow hunyuan-mt free translate option, sensevoice default kept");
        check(Core.keyMismatchHint(Core.PRESET_ZHIPU, "0123456789abcdef.0123456789abcdef").isEmpty()
            && Core.keyMismatchHint(Core.PRESET_ZHIPU, "sk-abc").contains("id.secret")
            && Core.keyMismatchHint(Core.PRESET_ZHIPU, "gsk_abc").contains("id.secret")
            && Core.keyMismatchHint(Core.PRESET_ZHIPU, "nodothere").contains("中间有点")
            && Core.keyMismatchHint(Core.PRESET_ZHIPU, "").contains("实名")
            && Core.looksLikeZhipuKey("0123456789abcdef.0123456789abcdef")
            && !Core.looksLikeZhipuKey("sk-abc.def"),
            "v0.18 zhipu key format hints");
        check(Core.PRESET_ZHIPU.equals(Core.providerIdForConfig(Core.ZHIPU_BASE, "sk-wrong"))
            && Core.PRESET_ZHIPU.equals(Core.providerIdForConfig("",
                "0123456789abcdef.0123456789abcdef"))
            && Core.PRESET_SILICONFLOW.equals(Core.providerIdForConfig("", "sk-x"))
            && Core.PRESET_BAILIAN.equals(Core.providerIdForConfig(Core.BAILIAN_BASE, "sk-x")),
            "v0.18 classify: zhipu domain/key, sk- fallback stays siliconflow");
        check(Core.providerFreeNote(Core.PRESET_SILICONFLOW).contains("长期免费")
            && Core.providerFreeNote(Core.PRESET_ZHIPU).contains("长期免费")
            && Core.providerFreeNote(Core.PRESET_ZHIPU).contains("转录付费")
            && Core.providerFreeNote(Core.PRESET_BAILIAN).contains("90 天")
            && Core.providerFreeNote(Core.PRESET_BAILIAN).contains("用完即停")
            && Core.providerFreeNote(Core.PRESET_GROQ).contains("科学上网")
            && Core.providerFreeNote("custom").isEmpty(),
            "v0.18 provider free-nature labels");
        Core.activateAiSlot(slots, Core.PRESET_ZHIPU, new String[]{Core.ZHIPU_BASE,
            "0123456789abcdef.0123456789abcdef",
            Core.ZHIPU_TRANSCRIBE_MODEL, Core.ZHIPU_CHAT_MODEL});
        check(Core.PRESET_ZHIPU.equals(Core.activeAiProvider(slots))
            && Core.ZHIPU_BASE.equals(slots.get("ai_base"))
            && "sk-sfkey".equals(Core.loadAiSlot(slots, Core.PRESET_SILICONFLOW)[1])
            && "sk-bailiankey".equals(Core.loadAiSlot(slots, Core.PRESET_BAILIAN)[1])
            && "gsk_groqkey".equals(Core.loadAiSlot(slots, Core.PRESET_GROQ)[1])
            && Core.configuredOtherProviders(Core.PRESET_ZHIPU, slots).size() == 3
            && Core.AI_PROVIDER_IDS.length == 5,
            "v0.18 four slots keep own keys, three others configured");
        java.util.Map<String, String> dual = new java.util.HashMap<>();
        dual.put("ai_base", Core.SILICONFLOW_BASE);
        dual.put("ai_key", "sk-old");
        dual.put("ai_model", Core.SILICONFLOW_TRANSCRIBE_MODEL);
        dual.put("ai_chat_model", Core.SILICONFLOW_CHAT_MODEL);
        dual.put(Core.aiSlotPrefKey(Core.PRESET_GROQ, "base"), Core.GROQ_BASE);
        dual.put(Core.aiSlotPrefKey(Core.PRESET_GROQ, "key"), "gsk_old2");
        dual.put("ai_active_provider", Core.PRESET_SILICONFLOW);
        check(Core.PRESET_SILICONFLOW.equals(Core.migrateAiSlots(dual))
            && "sk-old".equals(Core.loadAiSlot(dual, Core.PRESET_SILICONFLOW)[1])
            && "gsk_old2".equals(Core.loadAiSlot(dual, Core.PRESET_GROQ)[1])
            && !Core.aiProviderConfigured(dual, Core.PRESET_ZHIPU)
            && Core.ZHIPU_BASE.equals(Core.loadAiSlot(dual, Core.PRESET_ZHIPU)[0])
            && Core.ZHIPU_CHAT_MODEL.equals(Core.loadAiSlot(dual, Core.PRESET_ZHIPU)[3]),
            "v0.18 dual-slot migration keeps keys, zhipu defaults empty-key");
        check(Core.aiNetworkErrorMessage(Core.ZHIPU_BASE, "timeout").contains("智谱GLM")
            && Core.aiErrorMessage(401, "", Core.ZHIPU_BASE).contains("id.secret")
            && Core.aiErrorMessage(400, "model not found", Core.ZHIPU_BASE)
                .contains("glm-4.7-flash")
            && Core.aiErrorMessage(404, "", Core.ZHIPU_BASE).contains(Core.ZHIPU_BASE)
            && Core.aiTestResultMessage(404, Core.ZHIPU_BASE).contains("/models")
            && Core.aiTestResultMessage(401, Core.ZHIPU_BASE).contains("id.secret"),
            "v0.18 zhipu network/error/test messages incl /models tolerance");
        java.util.List<Integer> idx45 = new java.util.ArrayList<>();
        for (int i = 0; i < 45; i++) idx45.add(i);
        check(Core.translationBatches(idx45, Core.TRANSLATE_BATCH).size() == 3
            && Core.translateConcurrency(3, false) == 3
            && Core.TRANSLATE_FALLBACK_CONCURRENCY == 2
            && Core.aiErrorIsFatal("HTTP 404") && Core.aiErrorIsFatal("HTTP 403")
            && !Core.aiErrorIsFatal("HTTP 429"),
            "v0.18 translate scheduling: batches of 15, 3-way, fallback 2, fatal set");

        // ---------- v0.19 offline transcription ----------
        // model constants / download sources / size validation / state
        check(Core.OFFLINE_MODEL_BYTES == 239233841L && Core.OFFLINE_TOKENS_BYTES == 315894L
            && Core.offlineExpectedBytes("model.int8.onnx") == 239233841L
            && Core.offlineExpectedBytes("tokens.txt") == 315894L
            && Core.offlineDownloadUrls("model.int8.onnx")[0].startsWith("https://hf-mirror.com/csukuangfj/")
            && Core.offlineDownloadUrls("model.int8.onnx")[1].startsWith("https://huggingface.co/csukuangfj/")
            && Core.offlineDownloadUrls("tokens.txt")[0].endsWith("/tokens.txt"),
            "v0.19 model sizes + hf-mirror first, huggingface fallback urls");
        check(Core.offlineModelReady(239233841L, 315894L)
            && !Core.offlineModelReady(239233840L, 315894L)
            && !Core.offlineModelReady(0, 0)
            && Core.offlineFileSizeOk(315894L, 315894L)
            && !Core.offlineFileSizeOk(315895L, 315894L),
            "v0.19 exact size validation for model/tokens");
        check("ready".equals(Core.offlineModelState(239233841L, 315894L, 0))
            && "missing".equals(Core.offlineModelState(0, 0, 0))
            && "partial".equals(Core.offlineModelState(0, 0, 5000000))
            && "partial".equals(Core.offlineModelState(0, 315894L, 0))
            && "corrupt".equals(Core.offlineModelState(12345, 315894L, 0))
            && "corrupt".equals(Core.offlineModelState(239233841L, 999, 0)),
            "v0.19 model state ready/missing/partial/corrupt");
        check(Core.offlineDownloadPercent(0, Core.OFFLINE_TOTAL_BYTES) == 0
            && Core.offlineDownloadPercent(Core.OFFLINE_TOTAL_BYTES / 2, Core.OFFLINE_TOTAL_BYTES) == 49
            && Core.offlineDownloadPercent(Core.OFFLINE_TOTAL_BYTES, Core.OFFLINE_TOTAL_BYTES) == 100
            && Core.offlineDownloadPercent(999999999L, Core.OFFLINE_TOTAL_BYTES) == 100
            && Core.offlineDownloadPercent(5, 0) == 0,
            "v0.19 download percent clamped");
        check(Core.isArm64Supported(new String[]{"arm64-v8a", "armeabi-v7a"})
            && !Core.isArm64Supported(new String[]{"armeabi-v7a"})
            && !Core.isArm64Supported(new String[]{})
            && !Core.isArm64Supported(null),
            "v0.19 arm64 abi detection");

        // channel mixdown + pcm16 + resample
        float[] stereo = {1f, -1f, 0.5f, 0.5f, 0.2f, 0.4f};
        float[] mono19 = Core.mixDownToMono(stereo, 2);
        check(mono19.length == 3 && Math.abs(mono19[0]) < 0.001 && Math.abs(mono19[1] - 0.5f) < 0.001
            && Math.abs(mono19[2] - 0.3f) < 0.001
            && Core.mixDownToMono(stereo, 1).length == 6
            && Core.mixDownToMono(null, 2).length == 0,
            "v0.19 stereo mixdown to mono");
        float[] pcm = Core.pcm16ToMonoFloat(new short[]{32767, -32768, 16384, 16384}, 2);
        check(pcm.length == 2 && Math.abs(pcm[0]) < 0.001 && Math.abs(pcm[1] - 0.5f) < 0.001,
            "v0.19 pcm16 stereo to mono float");
        float[] ramp = new float[44100];
        for (int i = 0; i < ramp.length; i++) ramp[i] = i / 44100f;
        float[] down = Core.resampleLinear(ramp, 44100, 16000);
        check(down.length == 16000 && Math.abs(down[0]) < 0.001
            && Math.abs(down[8000] - 0.5f) < 0.01
            && Core.resampleLinear(ramp, 16000, 16000).length == 44100
            && Core.resampleLinear(new float[0], 44100, 16000).length == 0,
            "v0.19 resample 44.1k to 16k linear");
        float[] up = Core.resampleLinear(new float[]{0f, 1f}, 8000, 16000);
        check(up.length == 4 && up[0] == 0f && Math.abs(up[1] - 0.5f) < 0.001 && up[3] == 1f,
            "v0.19 resample upsample interpolates");
        float[] conv = Core.convertTo16kMono(new float[88200], 2, 44100);
        check(conv.length == 16000, "v0.19 convert stereo 44.1k to 16k mono length");

        // VAD segmentation
        check(Core.segmentAudio(new float[16000 * 3]).isEmpty()
            && Core.segmentAudio(new float[0]).isEmpty()
            && Core.segmentAudio(null).isEmpty(),
            "v0.19 vad silence yields no segments");
        float[] twoBursts = new float[16000 * 10];
        for (int i = 16000; i < 16000 * 3; i++) twoBursts[i] = (i % 2 == 0 ? 0.3f : -0.3f);
        for (int i = 16000 * 6; i < 16000 * 8; i++) twoBursts[i] = (i % 2 == 0 ? 0.3f : -0.3f);
        List<Core.AudioSegment> segs = Core.segmentAudio(twoBursts);
        check(segs.size() == 2
            && segs.get(0).startSec() > 0.5 && segs.get(0).startSec() < 1.1
            && segs.get(0).endSec() > 2.9 && segs.get(0).endSec() < 3.5
            && segs.get(1).startSec() > 5.5 && segs.get(1).startSec() < 6.1
            && segs.get(0).endSample <= segs.get(1).startSample,
            "v0.19 vad two speech bursts with padding, non-overlapping");
        float[] continuous = new float[16000 * 60];
        for (int i = 0; i < continuous.length; i++)
            continuous[i] = (i % 2 == 0 ? 0.3f : -0.3f);
        List<Core.AudioSegment> cappedSegs = Core.segmentAudio(continuous);
        boolean capOk = cappedSegs.size() >= 3;
        for (int i = 0; i < cappedSegs.size(); i++) {
            if (cappedSegs.get(i).durationSec() > Core.OFFLINE_MAX_SEGMENT_SEC + 0.01) capOk = false;
            if (i > 0 && cappedSegs.get(i).startSample < cappedSegs.get(i - 1).endSample) capOk = false;
        }
        check(capOk && cappedSegs.get(cappedSegs.size() - 1).endSample == continuous.length,
            "v0.19 vad continuous speech capped at 25s windows covering audio");
        float[] quiet = new float[16000 * 4];
        for (int i = 16000; i < 16000 * 3; i++) quiet[i] = (i % 2 == 0 ? 0.02f : -0.02f);
        check(Core.segmentAudio(quiet).size() == 1,
            "v0.19 vad quiet speech still detected");

        // SenseVoice tag cleanup + token joining
        check(Core.isSenseVoiceTag("<|en|>") && Core.isSenseVoiceTag("<|Speech|>")
            && !Core.isSenseVoiceTag("hello") && !Core.isSenseVoiceTag(null)
            && Core.cleanTranscriptionText("<|en|><|NEUTRAL|><|Speech|><|woitn|>Hello world.")
                .equals("Hello world."),
            "v0.19 sensevoice special tag cleanup");
        check(Core.joinTokens(new String[]{"<|en|>", "▁Hello", "▁world", ".",
                "▁How", "▁are", "▁you", "?"})
                .equals("Hello world. How are you?")
            && Core.joinTokens(new String[]{"▁I", "▁don", "'", "t", "▁know", "."})
                .equals("I don't know.")
            && Core.joinTokens(new String[]{"▁play", "ing", "▁foot", "ball"})
                .equals("playing football")
            && Core.joinTokens(null).isEmpty(),
            "v0.19 sentencepiece token joining (word starts, subwords, contractions)");

        // token timestamps -> sentence cues with segment offset
        String[] toks = {"<|en|>", "▁Hello", "▁world", ".", "▁How", "▁are", "▁you", "?"};
        float[] ts = {0f, 0.10f, 0.50f, 0.90f, 1.60f, 1.90f, 2.10f, 2.40f};
        float[] durs = {0f, 0.4f, 0.4f, 0.1f, 0.3f, 0.2f, 0.3f, 0.1f};
        List<Core.Cue> tcues = Core.cuesFromTokens(toks, ts, durs, 10.0, 13.0, "");
        check(tcues.size() == 2
            && tcues.get(0).text.equals("Hello world.")
            && tcues.get(0).startMs == 9750 && tcues.get(0).endMs == 11000
            && tcues.get(1).text.equals("How are you?")
            && tcues.get(1).startMs == 11250 && tcues.get(1).endMs == 12500,
            "v0.19 token timestamps map to cues with offset");
        // abbreviation does not split; fragment merges into previous
        String[] toks2 = {"▁Mr", ".", "▁Smith", "▁is", "▁here", ".", "▁Yeah", "."};
        float[] ts2 = {0f, 0.3f, 0.5f, 0.9f, 1.1f, 1.5f, 2.0f, 2.3f};
        List<Core.Cue> tcues2 = Core.cuesFromTokens(toks2, ts2, null, 0, 3.0, "");
        check(tcues2.size() == 1 && tcues2.get(0).text.equals("Mr. Smith is here. Yeah."),
            "v0.19 token cues abbreviation no-split + fragment merge");
        // fallback to plain text when tokens/timestamps unusable
        List<Core.Cue> fb = Core.cuesFromTokens(null, null, null, 5.0, 13.0,
            "<|en|>Hello world. How are you today?");
        check(fb.size() == 2 && fb.get(0).startMs == 5000
            && fb.get(0).text.equals("Hello world.")
            && fb.get(1).endMs == 13000,
            "v0.19 token fallback estimates from cleaned text over segment span");
        check(Core.cuesFromTokens(new String[]{"<|en|>", "<|Speech|>"},
                new float[]{0f, 0.1f}, null, 0, 2.0, "").isEmpty(),
            "v0.19 all-tag tokens yield no cues");
        // long run without sentence punctuation breaks at clause boundary
        StringBuilder longToks = new StringBuilder();
        java.util.List<String> lt = new java.util.ArrayList<>();
        java.util.List<Float> lts = new java.util.ArrayList<>();
        String[] words = {"one","two","three","four","five","six","seven","eight","nine","ten",
            "eleven","twelve","thirteen","fourteen","fifteen","sixteen","seventeen","eighteen",
            "nineteen","twenty","twentyone","twentytwo","twentythree","twentyfour","twentyfive"};
        for (int i = 0; i < words.length; i++) {
            lt.add("▁" + words[i] + (i == 11 ? "," : ""));
            lts.add(i * 0.3f);
        }
        float[] ltsArr = new float[lts.size()];
        for (int i = 0; i < lts.size(); i++) ltsArr[i] = lts.get(i);
        List<Core.Cue> longCues = Core.cuesFromTokens(
            lt.toArray(new String[0]), ltsArr, null, 0, 9.0, "");
        check(longCues.size() >= 2
            && longCues.get(0).endMs <= longCues.get(1).startMs + 300,
            "v0.19 long token run clause-breaks into multiple cues");

        // ---------- v0.20 offline crash fixes ----------
        check(Core.offlineExpectedSha256("model.int8.onnx").length() == 64
            && Core.offlineExpectedSha256("tokens.txt").length() == 64
            && !Core.offlineExpectedSha256("model.int8.onnx")
                .equals(Core.offlineExpectedSha256("tokens.txt")),
            "v0.20 model sha256 constants present and distinct");
        check(Core.offlineSha256Ok(Core.OFFLINE_MODEL_SHA256, "model.int8.onnx")
            && Core.offlineSha256Ok(Core.OFFLINE_MODEL_SHA256.toUpperCase(), "model.int8.onnx")
            && !Core.offlineSha256Ok(Core.OFFLINE_TOKENS_SHA256, "model.int8.onnx")
            && !Core.offlineSha256Ok(null, "model.int8.onnx")
            && !Core.offlineSha256Ok("", "tokens.txt"),
            "v0.20 sha256 match is exact per file");
        String crumb = Core.offlineBreadcrumb(Core.OFFLINE_STEP_LOAD_MODEL, 123456789L,
            "/data/model.int8.onnx|extra\nline");
        String[] parsedCrumb = Core.parseOfflineBreadcrumb(crumb);
        check(parsedCrumb != null && parsedCrumb[0].equals("load_model")
            && parsedCrumb[1].equals("123456789")
            && !parsedCrumb[2].contains("|") && !parsedCrumb[2].contains("\n"),
            "v0.20 breadcrumb round-trips and sanitizes detail");
        check(Core.parseOfflineBreadcrumb(null) == null
            && Core.parseOfflineBreadcrumb("") == null
            && Core.parseOfflineBreadcrumb("garbage") == null
            && Core.parseOfflineBreadcrumb("step|notanumber|x") == null,
            "v0.20 invalid breadcrumbs rejected");
        check(Core.offlineStepLabel(Core.OFFLINE_STEP_LOAD_JNI).contains("sherpa")
            && Core.offlineStepLabel(Core.OFFLINE_STEP_RECOGNIZE).contains("识别")
            && Core.offlineStepLabel("whatever").equals("whatever")
            && Core.offlineStepLabel(null).length() > 0,
            "v0.20 step labels readable");
        // incremental resampler vs whole-file resampleLinear
        float[] sig = new float[44100];
        for (int i = 0; i < sig.length; i++)
            sig[i] = (float) Math.sin(2 * Math.PI * 440 * i / 44100.0);
        float[] whole = Core.resampleLinear(sig, 44100, 16000);
        Core.Resampler rs = new Core.Resampler(44100, 16000);
        java.util.List<Float> inc = new java.util.ArrayList<>();
        for (int off = 0; off < sig.length; off += 1000) {
            float[] chunk = java.util.Arrays.copyOfRange(sig, off,
                Math.min(sig.length, off + 1000));
            for (float v : rs.feed(chunk)) inc.add(v);
        }
        for (float v : rs.finish()) inc.add(v);
        boolean close = Math.abs(inc.size() - whole.length) <= 1;
        double maxDiff = 0;
        for (int i = 0; i < Math.min(inc.size(), whole.length); i++)
            maxDiff = Math.max(maxDiff, Math.abs(inc.get(i) - whole[i]));
        check(close && maxDiff < 0.01,
            "v0.20 incremental resampler matches whole-file (len " + inc.size()
                + " vs " + whole.length + ", maxDiff " + maxDiff + ")");
        Core.Resampler same = new Core.Resampler(16000, 16000);
        check(same.feed(new float[]{0.1f, -0.2f}).length == 2
            && same.finish().length == 0,
            "v0.20 resampler same-rate passthrough");
        Core.Resampler upRs = new Core.Resampler(8000, 16000);
        int upLen = upRs.feed(new float[8000]).length + upRs.finish().length;
        check(Math.abs(upLen - 16000) <= 1, "v0.20 resampler upsample length");

        // v0.21: self-test synthetic audio (2s @16kHz, bounded amplitude,
        // tone + silence structure, not all-zero)
        float[] st = Core.selfTestSamples();
        double stMax = 0; int stNonZero = 0;
        for (float v : st) { stMax = Math.max(stMax, Math.abs(v)); if (v != 0) stNonZero++; }
        check(st.length == Core.OFFLINE_SAMPLE_RATE * 2 && stMax <= 0.31
            && stMax > 0.25 && stNonZero > st.length / 2
            && stNonZero < st.length,
            "v0.21 self-test samples shape/amplitude");

        // ---------- v0.22 garbage cues / prompt echo / word card ----------
        check(Core.isGarbageCueText("で。") && Core.isGarbageCueText("。")
            && Core.isGarbageCueText("...") && Core.isGarbageCueText("")
            && Core.isGarbageCueText(null) && Core.isGarbageCueText("♪♪")
            && Core.isGarbageCueText("啊。"),
            "v0.22 garbage cue text detected (kana/punct/music)");
        check(!Core.isGarbageCueText("Good evening.") && !Core.isGarbageCueText("I.")
            && !Core.isGarbageCueText("365") && !Core.isGarbageCueText("Yeah."),
            "v0.22 real short cues kept");
        java.util.List<Core.Cue> gc = new java.util.ArrayList<>();
        gc.add(new Core.Cue(0, 1000, "で。"));
        gc.add(new Core.Cue(1000, 3000, "Good evening."));
        gc.add(new Core.Cue(3000, 4000, "。"));
        check(Core.filterGarbageCues(gc).size() == 1
            && Core.filterGarbageCues(gc).get(0).text.equals("Good evening."),
            "v0.22 filterGarbageCues drops intro garbage");
        String verboseGarbage = "{\"text\":\"x\",\"segments\":["
            + "{\"start\":0.0,\"end\":1.0,\"text\":\"。\"},"
            + "{\"start\":1.0,\"end\":3.0,\"text\":\" Hello Daniel speaking.\"}]}";
        java.util.List<Core.Cue> vg = Core.parseTranscription(verboseGarbage);
        check(vg.size() == 1 && vg.get(0).text.contains("Hello"),
            "v0.22 cloud transcription pure-punct segment filtered");
        java.util.List<Core.Cue> tokGarbage = Core.cuesFromTokens(
            new String[]{"で", "。", "▁Good", "▁evening", "."},
            new float[]{0.1f, 0.4f, 1.0f, 1.5f, 2.0f}, null, 0, 3.0, "");
        check(tokGarbage.size() == 1 && tokGarbage.get(0).text.equals("Good evening."),
            "v0.22 offline token garbage group filtered");
        check(Core.missingTranslationIndexes(gc).size() == 1,
            "v0.22 garbage cues never sent to translator");
        check(Core.translationLooksLikePromptEcho(
                "共有11句话，请按照相同的编号逐行返回中文译文。")
            && Core.translationLooksMisaligned(".",
                "共有11句话，请按照相同的编号逐行返回中文译文。")
            && !Core.translationLooksLikePromptEcho("你好，我是丹尼尔。"),
            "v0.22 prompt-echo translation detected and rejected");
        java.util.List<Core.Cue> echoCues = new java.util.ArrayList<>();
        echoCues.add(new Core.Cue(0, 1000, "Hello there."));
        java.util.Map<Integer, String> echoLines = new java.util.LinkedHashMap<>();
        echoLines.put(1, "共有1句话，请按相同编号逐行返回中文译文。");
        check(Core.applyNumberedTranslations(echoCues, echoLines,
                java.util.Arrays.asList(0)) == 0
            && echoCues.get(0).translation.isEmpty(),
            "v0.22 echoed prompt not applied as translation");
        String batchUser = Core.batchTranslateUser(echoCues,
            java.util.Arrays.asList(0), "Qwen/Qwen3-8B");
        check(batchUser.contains("<<<待译开始>>>")
            && batchUser.contains("1. Hello there.")
            && !batchUser.contains("逐行返回"),
            "v0.22 batch user body has markers, no instructions");
        String mtUser = Core.batchTranslateUser(echoCues,
            java.util.Arrays.asList(0), "tencent/Hunyuan-MT-7B");
        check(Core.isTranslationOnlyModel("tencent/Hunyuan-MT-7B")
            && !Core.isTranslationOnlyModel("Qwen/Qwen3-8B")
            && mtUser.trim().equals("1. Hello there.")
            && !Core.batchTranslateSystem("tencent/Hunyuan-MT-7B").contains("待译"),
            "v0.22 Hunyuan-MT gets minimal prompt");
        Core.WordCard wc = Core.parseWordCard(
            "英音：/vəˈkæbjələri/\n美音：/vəˈkæbjəleri/\n词性：n.\n"
            + "释义：词汇；词汇量\n本句释义：指本课要讲的这些单词。\n"
            + "常见搭配：vocabulary test（词汇测试）；rich vocabulary（丰富的词汇）\n"
            + "例句：Reading builds vocabulary.\n例句翻译：阅读能积累词汇。");
        check(wc.structured() && wc.phoneticUk.contains("kæb")
            && wc.phoneticUs.contains("kæb") && wc.pos.equals("n.")
            && wc.meaning.contains("词汇量") && wc.contextMeaning.contains("本课")
            && wc.collocations.size() == 2
            && wc.exampleEn.contains("Reading") && wc.exampleZh.contains("阅读"),
            "v0.22 word card structured parse");
        Core.WordCard oldWc = Core.parseWordCard(
            "英 /ʌpˈɡreɪd/ 美 /ʌpˈɡreɪd/词性：v. 升级；提升；改进"
            + "本句释义：在酒店里，有人正在办理入住手续，并申请了房间升级。"
            + "常见搭配：upgrade to（升级到）；upgrade an upgrade（升级）");
        check(oldWc.phoneticUk.contains("ɡreɪd") && oldWc.pos.equals("v.")
            && oldWc.contextMeaning.contains("酒店")
            && oldWc.collocations.size() == 2,
            "v0.22 word card old run-together format tolerated");
        check(!Core.parseWordCard("just some english text").structured(),
            "v0.22 unparseable word reply falls back to markdown");
        check(Core.normalizeOfflineLanguage("en").equals("en")
            && Core.normalizeOfflineLanguage("auto").equals("")
            && Core.normalizeOfflineLanguage(null).equals("en")
            && Core.normalizeOfflineLanguage("whatever").equals("en"),
            "v0.22 offline language defaults to English");

        // v0.23 embedded subtitle parsing / pairing / video / auto-pronounce
        check(!Core.AUTO_PRONOUNCE_DEFAULT, "v0.23 auto-pronounce defaults off");
        check(Core.isSubtitleMime("text/vtt") && Core.isSubtitleMime("application/x-subrip")
            && Core.isSubtitleMime("text/x-ssa") && !Core.isSubtitleMime("video/avc")
            && !Core.isSubtitleMime("audio/mp4a-latm") && !Core.isSubtitleMime(null),
            "v0.23 subtitle mime detection");
        byte[] tx3gText = "Good evening.".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        byte[] tx3g = new byte[tx3gText.length + 2];
        tx3g[0] = (byte) (tx3gText.length >> 8); tx3g[1] = (byte) tx3gText.length;
        System.arraycopy(tx3gText, 0, tx3g, 2, tx3gText.length);
        Core.Cue txCue = Core.parseEmbeddedCue("text/tx3g", tx3g, tx3g.length, 1000, 3500);
        check(txCue != null && txCue.text.equals("Good evening.")
            && txCue.startMs == 1000 && txCue.endMs == 3500,
            "v0.23 tx3g embedded cue parse");
        byte[] vttSample = "<i>Hello</i> Daniel.".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Core.Cue vttCue = Core.parseEmbeddedCue("text/vtt", vttSample, vttSample.length, 0, 2000);
        check(vttCue != null && vttCue.text.equals("Hello Daniel."),
            "v0.23 vtt embedded cue strips tags");
        String assLine = "Dialogue: 0,0:00:01.00,0:00:03.00,Default,,0,0,0,,"
            + "{\\pos(960,900)}No, I'm still working on it.\\N我还在看菜单。";
        byte[] assBytes = assLine.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Core.Cue assCue = Core.parseEmbeddedCue("text/x-ass", assBytes, assBytes.length, 1000, 3000);
        check(assCue != null && assCue.text.startsWith("No, I'm still working")
            && assCue.text.contains("我还在看菜单") && !assCue.text.contains("pos("),
            "v0.23 ass dialogue parse strips override tags");
        check(Core.parseEmbeddedCue("text/vtt", new byte[]{'.'}, 1, 0, 1000) == null,
            "v0.23 embedded garbage sample dropped");
        java.util.List<Core.Cue> enTrack = new java.util.ArrayList<>();
        enTrack.add(new Core.Cue(0, 2000, "Good evening, my name is Fabio."));
        enTrack.add(new Core.Cue(2000, 4000, "May I take your order please?"));
        java.util.List<Core.Cue> zhTrack = new java.util.ArrayList<>();
        zhTrack.add(new Core.Cue(0, 2000, "晚上好，我叫法比奥。"));
        zhTrack.add(new Core.Cue(2000, 4000, "可以为您点餐了吗？"));
        java.util.List<Core.Cue> mixedTrack = new java.util.ArrayList<>();
        mixedTrack.add(new Core.Cue(0, 2000, "Good evening.\n晚上好。"));
        mixedTrack.add(new Core.Cue(2000, 4000, "May I take your order?\n可以点餐了吗？"));
        check(Core.subtitleLanguage(enTrack).equals("en")
            && Core.subtitleLanguage(zhTrack).equals("zh")
            && Core.subtitleLanguage(mixedTrack).equals("mixed"),
            "v0.23 embedded track language classify");
        String[] split = Core.splitBilingualCue("晚上好。\nGood evening.");
        check(split[0].equals("Good evening.") && split[1].equals("晚上好。"),
            "v0.23 bilingual cue split either order");
        // shift-by-one regression: zh windows extend into the next sentence,
        // greedy max-overlap stole the next translation; DP must not shift
        java.util.List<Core.Cue> enShift = new java.util.ArrayList<>();
        enShift.add(new Core.Cue(50000, 52000, "No, I'm still working on it."));
        enShift.add(new Core.Cue(52000, 55000, "This menu is not even in English."));
        enShift.add(new Core.Cue(55000, 57000, "What's good here?"));
        java.util.List<Core.Cue> zhShift = new java.util.ArrayList<>();
        zhShift.add(new Core.Cue(50000, 54500, "不，我还在看。"));
        zhShift.add(new Core.Cue(52000, 57500, "这份菜单甚至都不是用英语写的。"));
        zhShift.add(new Core.Cue(55000, 58000, "这里有什么好吃的呢？"));
        check(Core.alignTranslations(enShift, zhShift) == 3
            && enShift.get(0).translation.equals("不，我还在看。")
            && enShift.get(1).translation.contains("菜单甚至")
            && enShift.get(2).translation.contains("好吃"),
            "v0.23 align translations no shift-by-one");
        // v0.40 speeds incl. 2.0x + video height cap 30%
        check(Core.SPEEDS.length == 7 && Core.SPEEDS[6] == 2.0f
            && Core.nextSpeed(1.5f) == 1.75f && Core.nextSpeed(1.75f) == 2.0f
            && Core.nextSpeed(2.0f) == 0.5f && Core.nextSpeed(0.5f) == 0.75f
            && Core.normalizeSpeed(2.0f) == 2.0f && Core.normalizeSpeed(9f) == 2.0f
            && Core.normalizeSpeed(0f) == 0.5f,
            "v0.40 speed ladder incl 2.0x");
        check(Core.videoMaxHeight(2400) == 720 && Core.videoMaxHeight(100) == 80
            && Core.videoHeightForWidth(1080, 1920, 1080, Core.videoMaxHeight(2000), 180) == 600,
            "v0.40 video cap 30% screen");
        check(Core.videoHeightForWidth(1080, 1920, 1080, 900, 210) == 607
            && Core.videoHeightForWidth(1080, 640, 480, 500, 210) == 500
            && Core.videoHeightForWidth(1080, 0, 0, 900, 210) == 210,
            "v0.23 video aspect height");

        // v0.24 non-speech hallucination filtering (footsteps/ring -> filler)
        java.util.List<Core.Cue> steps = new java.util.ArrayList<>();
        steps.add(new Core.Cue(1000, 1400, "Yeah."));
        steps.add(new Core.Cue(2000, 2400, "Yeah."));
        steps.add(new Core.Cue(3000, 3300, "I."));
        steps.add(new Core.Cue(9000, 12000, "Hello, I am here to see Mr. Corleian."));
        steps.add(new Core.Cue(12500, 14500, "Right this way, sir."));
        List<Core.Cue> stepsFiltered = Core.filterHallucinationCues(steps);
        check(stepsFiltered.size() == 2
            && stepsFiltered.get(0).text.startsWith("Hello"),
            "v0.24 footsteps Yeah Yeah I hallucination dropped");
        java.util.List<Core.Cue> ring = new java.util.ArrayList<>();
        ring.add(new Core.Cue(0, 400, "The."));
        ring.add(new Core.Cue(6000, 9000, "Hello, Daniel speaking."));
        check(Core.filterHallucinationCues(ring).size() == 1,
            "v0.24 phone-ring The hallucination dropped");
        // real dialogue short answers adjacent to speech are kept
        java.util.List<Core.Cue> realShort = new java.util.ArrayList<>();
        realShort.add(new Core.Cue(0, 2000, "Are you ready to order?"));
        realShort.add(new Core.Cue(2300, 2700, "Yeah."));
        realShort.add(new Core.Cue(3000, 3400, "Yeah."));
        realShort.add(new Core.Cue(3600, 6000, "I will have the soup, please."));
        check(Core.filterHallucinationCues(realShort).size() == 4,
            "v0.24 real Yeah answers in dialogue kept");
        java.util.List<Core.Cue> tinyDur = new java.util.ArrayList<>();
        tinyDur.add(new Core.Cue(0, 2000, "How are you today?"));
        tinyDur.add(new Core.Cue(2100, 2200, "Oh."));
        tinyDur.add(new Core.Cue(2400, 4500, "I am feeling quite ill."));
        check(Core.filterHallucinationCues(tinyDur).size() == 2,
            "v0.24 implausibly short filler dropped");
        check(Core.filterHallucinationCues(java.util.Collections.singletonList(
                new Core.Cue(0, 400, "Yeah."))).size() == 1,
            "v0.24 never filter transcript to empty");
        // cloud transcription path applies the same filter
        String cloudSteps = "{\"segments\":["
            + "{\"start\":0.0,\"end\":0.4,\"text\":\" Yeah.\"},"
            + "{\"start\":1.0,\"end\":1.4,\"text\":\" Yeah.\"},"
            + "{\"start\":8.0,\"end\":11.0,\"text\":\" Hello, Daniel speaking.\"}]}";
        check(Core.parseTranscription(cloudSteps).size() == 1,
            "v0.24 cloud transcription hallucination filtered");
        // Silero VAD span normalization: pad/merge/drop-short/cap
        java.util.List<long[]> vadRaw = new java.util.ArrayList<>();
        vadRaw.add(new long[]{16000, 48000});          // 1-3s speech
        vadRaw.add(new long[]{56000, 80000});          // 3.5-5s, gap 0.5s -> merge
        vadRaw.add(new long[]{160000, 161600});        // 100ms blip -> drop
        vadRaw.add(new long[]{320000, 320000 + 16000L * 40}); // 40s -> cap split
        List<Core.AudioSegment> vadSegs = Core.normalizeVadSegments(vadRaw, 16000 * 70);
        check(vadSegs.size() == 3
            && Math.abs(vadSegs.get(0).startSec() - 0.7) < 0.01
            && Math.abs(vadSegs.get(0).endSec() - 5.2) < 0.01
            && vadSegs.get(1).durationSec() <= 25.01
            && vadSegs.get(2).durationSec() <= 25.01,
            "v0.24 silero vad spans pad merge drop-short cap");
        check(Core.normalizeVadSegments(new java.util.ArrayList<>(), 160000).isEmpty()
            && Core.normalizeVadSegments(null, 160000).isEmpty(),
            "v0.24 vad no speech yields no segments");
        // energy fallback: isolated 100ms thumps (footsteps) form no segment
        float[] thumps = new float[16000 * 6];
        for (int k = 0; k < 8; k++) {
            int thumpStart = (int) (k * 0.7 * 16000);
            for (int i = 0; i < 1600 && thumpStart + i < thumps.length; i++)
                thumps[thumpStart + i] = (i % 2 == 0 ? 0.5f : -0.5f);
        }
        check(Core.segmentAudio(thumps).isEmpty(),
            "v0.24 energy fallback ignores footstep thumps");
        // tap-cue seek target clamping
        check(Core.cueSeekTargetMs(5000, 60000) == 4650
            && Core.cueSeekTargetMs(60000, 60000) == 59650
            && Core.cueSeekTargetMs(-100, 60000) == 0
            && Core.cueSeekTargetMs(5000, 0) == 4650
            && Core.cueSeekTargetMs(5000, -1) == 4650
            && Core.cueSeekTargetMs(5000, 4800, 60000) == 4800
            && Core.cueSeekTargetMs(5000, 5200, 60000) == 5000
            && Core.cueSeekTargetMs(200, -1, 60000) == 0
            && Core.seekLandingOk(5350, 4650, 700)
            && !Core.seekLandingOk(6600, 4650, 700)
            && !Core.seekLandingOk(3000, 4650, 700),
            "v0.24 cue seek target clamped to duration");
        // v0.37 tap simulation: clicking cue N seeks inside cue N
        List<Core.Cue> tapCues = java.util.Arrays.asList(
            new Core.Cue(3000, 6000, "Hello, everyone, and welcome to English pod."),
            new Core.Cue(6200, 8000, "My name is Marco."),
            new Core.Cue(8200, 9500, "I'm Amira."));
        boolean tapOk = true;
        for (int i = 0; i < tapCues.size(); i++) {
            long tgt = Core.cueSeekTargetMs(tapCues.get(i).startMs,
                i > 0 ? tapCues.get(i - 1).endMs : -1, 569000);
            if (tgt > tapCues.get(i).startMs || tgt >= tapCues.get(i).endMs
                    || (i > 0 && tgt < tapCues.get(i - 1).endMs)) tapOk = false;
        }
        check(tapOk, "v0.37 tap cue N target inside cue N (index/target audit)");
        // v0.37 MP3 frame index: synthetic VBR (128k/64k alternating)
        // MPEG1 L3 44.1k: 128kbps frame=417B, 64kbps frame=208B, 1152 samples
        java.io.ByteArrayOutputStream mp3 = new java.io.ByteArrayOutputStream();
        mp3.write(new byte[]{'I','D','3',3,0,0,0,0,0,20}); // ID3v2, 20B tag
        mp3.write(new byte[20]);
        int frames = 200;
        for (int i = 0; i < frames; i++) {
            boolean hi = i % 2 == 0;
            int len = hi ? 417 : 208;
            byte[] fr = new byte[len];
            fr[0] = (byte) 0xFF; fr[1] = (byte) 0xFB;
            fr[2] = (byte) (hi ? 0x90 : 0x50); fr[3] = 0;
            mp3.write(fr);
        }
        Core.Mp3Index idx = Core.buildMp3Index(mp3.toByteArray());
        long expectDur = frames * 1152L * 1000 / 44100;
        check(idx != null && idx.frameCount() == frames
            && Math.abs(idx.durationMs - expectDur) <= 30
            && idx.offsets[0] == 30,
            "v0.37 mp3 index VBR frames/id3/duration");
        // frame lookup: time of frame 100, target just after -> frame 100
        int f100 = idx.frameForTime(idx.timesMs[100] + 5);
        int f0 = idx.frameForTime(0);
        int fEnd = idx.frameForTime(idx.durationMs + 5000);
        check(f100 == 100 && f0 == 0 && fEnd == frames - 1
            && idx.offsets[100] == 30 + 50L * (417 + 208),
            "v0.37 mp3 index frameForTime exact byte offset");
        check(Core.buildMp3Index(new byte[4096]) == null
            && Core.isMp3Name("a.MP3") && !Core.isMp3Name("a.m4a"),
            "v0.37 mp3 index rejects non-mp3");



        // ---- v0.25 vocab SRS / panorama / practice ----
        long t0 = 1700000000000L;
        Core.VocabEntry ve = new Core.VocabEntry();
        ve.word = "spaghetti"; ve.dueMs = t0;
        check(Core.dueCount(java.util.Arrays.asList(ve), t0) == 1
            && Core.masteryPercent(ve) == 0
            && "新词".equals(Core.stageLabel(ve)), "v0.25 new word due, zero mastery");
        // SM-2 ladder: good -> 2d, good -> 4d, good -> ~10d, easy grows faster
        Core.srsReview(ve, Core.GRADE_GOOD, t0);
        check(ve.intervalDays == 2 && ve.dueMs == t0 + 2 * Core.DAY_MS
            && ve.reps == 1 && ve.correct == 1, "v0.25 srs first good = 2 days");
        Core.srsReview(ve, Core.GRADE_GOOD, ve.dueMs);
        check(ve.intervalDays == 4, "v0.25 srs second good = 4 days");
        long dueBefore = ve.dueMs;
        Core.srsReview(ve, Core.GRADE_GOOD, dueBefore);
        check(ve.intervalDays >= 9 && ve.intervalDays <= 11
            && ve.dueMs == dueBefore + ve.intervalDays * Core.DAY_MS,
            "v0.25 srs interval grows by ease");
        check(Core.masteryPercent(ve) >= 50, "v0.25 mastery rises with interval");
        // forgot: relearn in 10 minutes, reps reset, ease drops but floored
        double easeBefore = ve.ease;
        Core.srsReview(ve, Core.GRADE_FORGOT, ve.dueMs);
        check(ve.intervalDays == 0 && ve.reps == 0 && ve.lapses == 1
            && ve.ease < easeBefore && ve.ease >= 1.3,
            "v0.25 srs forgot resets to relearn");
        check("10分钟后".equals(Core.srsPreviewLabel(ve, Core.GRADE_FORGOT))
            && Core.srsPreviewLabel(ve, Core.GRADE_EASY).endsWith("天后"),
            "v0.25 grade preview labels");
        // vague grows slower than easy from the same state
        Core.VocabEntry v1 = new Core.VocabEntry(); v1.word = "a";
        Core.VocabEntry v2 = new Core.VocabEntry(); v2.word = "b";
        Core.srsReview(v1, Core.GRADE_VAGUE, t0);
        Core.srsReview(v2, Core.GRADE_EASY, t0);
        check(v1.intervalDays == 1 && v2.intervalDays == 3,
            "v0.25 vague < easy first interval");
        // mastered: long interval + good accuracy
        Core.VocabEntry vm = new Core.VocabEntry();
        vm.word = "mastered"; vm.intervalDays = 45; vm.reps = 6;
        vm.correct = 9; vm.wrong = 1; vm.dueMs = t0 + 45 * Core.DAY_MS;
        check(Core.isMastered(vm) && "已掌握".equals(Core.stageLabel(vm))
            && Core.masteredCount(java.util.Arrays.asList(vm, ve)) == 1,
            "v0.25 mastered detection");
        // due queue: overdue first, future excluded; next due + labels
        Core.VocabEntry d1 = new Core.VocabEntry();
        d1.word = "old"; d1.dueMs = t0 - 3 * Core.DAY_MS;
        Core.VocabEntry d2 = new Core.VocabEntry();
        d2.word = "today"; d2.dueMs = t0 - 1000;
        Core.VocabEntry d3 = new Core.VocabEntry();
        d3.word = "future"; d3.dueMs = t0 + 5 * Core.DAY_MS;
        java.util.List<Core.VocabEntry> queue =
            Core.dueQueue(java.util.Arrays.asList(d3, d2, d1), t0);
        check(queue.size() == 2 && queue.get(0).word.equals("old")
            && queue.get(1).word.equals("today"), "v0.25 due queue overdue first");
        check(Core.nextDueMs(java.util.Arrays.asList(d1, d3), t0)
                == t0 + 5 * Core.DAY_MS
            && "已逾期3天".equals(Core.dueLabel(d1, t0))
            && "今天到期".equals(Core.dueLabel(d2, t0))
            && "5天后复习".equals(Core.dueLabel(d3, t0)),
            "v0.25 due labels + next due");
        // legacy migration keeps words, due immediately
        java.util.List<Core.VocabEntry> migrated =
            Core.migrateLegacyVocab(java.util.Arrays.asList("Spaghetti", " upgrade ", ""), t0);
        check(migrated.size() == 2 && migrated.get(0).word.equals("spaghetti")
            && migrated.get(0).dueMs == t0 && migrated.get(1).word.equals("upgrade"),
            "v0.25 legacy vocab migration");
        // JSON round trip with panorama + SRS fields
        ve.meaning = "意大利面；面条"; ve.roots = "spago 线 + -etti 小";
        ve.mnemonic = "丝滑的面条像线一样"; ve.imageKeyword = "spaghetti pasta";
        ve.collocations.add("spaghetti sauce（意面酱）");
        ve.sentence = "I love spaghetti."; ve.cueStartMs = 42000;
        String vjson = Core.vocabToJson(java.util.Arrays.asList(ve, vm));
        java.util.List<Core.VocabEntry> back = Core.vocabFromJson(vjson);
        check(back.size() == 2 && back.get(0).meaning.contains("意大利面")
            && back.get(0).collocations.size() == 1
            && back.get(0).cueStartMs == 42000
            && back.get(0).lapses == 1 && back.get(1).intervalDays == 45,
            "v0.25 vocab json round trip");
        check(Core.vocabFromJson("").isEmpty()
            && Core.vocabFromJson("not json").isEmpty(),
            "v0.25 vocab json tolerates garbage");
        // panorama card parse: new fields + apply to entry
        String detail = "英音：/spəˈɡeti/\n美音：/spəˈɡeti/\n词性：n.\n"
            + "释义：意大利面\n本句释义：这里指一盘意面\n"
            + "词根词缀：spago（线）+ -etti（小）\n记忆法：像一团线\n"
            + "常见搭配：spaghetti sauce（意面酱）；cook spaghetti（煮意面）\n"
            + "同义词：pasta（意大利面食）\n反义词：无\n"
            + "词形变化：不可数名词\n例句：She cooked spaghetti.\n"
            + "例句翻译：她煮了意大利面。\n图片关键词：spaghetti pasta plate";
        Core.WordCard wc2 = Core.parseWordCard(detail);
        Core.VocabEntry ve2 = new Core.VocabEntry(); ve2.word = "spaghetti";
        Core.applyWordCard(ve2, wc2);
        check(wc2.structured() && ve2.roots.contains("spago")
            && ve2.mnemonic.contains("线") && ve2.synonyms.contains("pasta")
            && ve2.antonyms.isEmpty() && ve2.forms.contains("不可数")
            && "spaghetti pasta plate".equals(ve2.imageKeyword)
            && ve2.hasDetail(), "v0.25 panorama card parse + apply");
        check(Core.wordDetailSystem().contains("词根词缀")
            && Core.wordDetailSystem().contains("图片关键词"),
            "v0.25 detail prompt has panorama fields");
        // choice questions: 4 options, correct present once, both modes,
        // works with a single saved word (fallback distractors)
        Core.VocabEntry target = new Core.VocabEntry();
        target.word = "upgrade"; target.meaning = "升级；提升";
        Core.ChoiceQuestion q0 = Core.buildChoice(target,
            java.util.Arrays.asList(target), 0, 42L);
        check(q0.options.size() == 4
            && q0.options.get(q0.correctIndex).equals("升级")
            && new java.util.HashSet<>(q0.options).size() == 4,
            "v0.25 choice word->meaning single-word pool");
        Core.VocabEntry other = new Core.VocabEntry();
        other.word = "vocabulary"; other.meaning = "词汇；词汇量";
        Core.ChoiceQuestion q1 = Core.buildChoice(target,
            java.util.Arrays.asList(target, other), 1, 7L);
        check(q1.options.size() == 4
            && q1.options.get(q1.correctIndex).equals("upgrade")
            && q1.options.contains("vocabulary"),
            "v0.25 choice meaning->word uses saved distractors");
        check("升级".equals(Core.firstMeaning("升级；提升；改进")),
            "v0.25 first meaning extraction");
        // spelling + cloze
        check(Core.checkSpelling(" Spaghetti ", "spaghetti")
            && !Core.checkSpelling("spagetti", "spaghetti"),
            "v0.25 spelling check");
        check(Core.spellingHint("upgrade").startsWith("u _ g"),
            "v0.25 spelling hint masks alternate letters");
        check("I love ______ for dinner.".equals(
                Core.makeCloze("I love spaghetti for dinner.", "spaghetti"))
            && "She ______ her phone.".equals(
                Core.makeCloze("She upgraded her phone.", "upgrade"))
            && Core.makeCloze("Nothing here.", "spaghetti").isEmpty(),
            "v0.25 cloze blanks word and inflected form");


        // v0.26 playlist sorting: natural order, same-lesson grouping
        check(Core.compareNaturalTitles("Lesson 2", "Lesson 10") < 0
            && Core.compareNaturalTitles("englishpod_0014dg", "englishpod_0016pb") < 0
            && Core.compareNaturalTitles("a01b2", "a1b10") < 0
            && Core.compareNaturalTitles("Lesson A", "Lesson B") < 0,
            "v0.26 natural title order");
        java.util.function.Function<String, Core.Item> mk = t -> {
            Core.Item it = new Core.Item();
            it.id = t; it.title = t; it.group = "Englishpod365";
            return it;
        };
        List<Core.Item> eps = java.util.Arrays.asList(
            mk.apply("englishpod_0020dg"), mk.apply("englishpod_0016pb"),
            mk.apply("englishpod_0014rv"), mk.apply("englishpod_0017dg"),
            mk.apply("englishpod_0014dg"), mk.apply("englishpod_0016dg"),
            mk.apply("englishpod_0014pb"), mk.apply("englishpod_0016rv"),
            mk.apply("englishpod_0002dg"), mk.apply("englishpod_0010dg"));
        List<Core.Item> rec = Core.sortItems(eps, Core.SORT_RECOMMENDED);
        StringBuilder recTitles = new StringBuilder();
        for (Core.Item it : rec) recTitles.append(it.title).append(' ');
        check(recTitles.toString().equals(
            "englishpod_0002dg englishpod_0010dg "
            + "englishpod_0014dg englishpod_0014pb englishpod_0014rv "
            + "englishpod_0016dg englishpod_0016pb englishpod_0016rv "
            + "englishpod_0017dg englishpod_0020dg "),
            "v0.26 recommended: numbers ascend, same lesson dg/pb/rv together");
        // mixed digit widths + video-style titles + unnumbered last
        List<Core.Item> mixed = Core.sortItems(java.util.Arrays.asList(
            mk.apply("10 - Dialogue"), mk.apply("2 - Dialogue"),
            mk.apply("001. Elementary - A"), mk.apply("intro notes"),
            mk.apply("1 - Dialogue")), Core.SORT_RECOMMENDED);
        check(mixed.get(0).title.startsWith("1 -")
            && mixed.get(1).title.startsWith("001")
            && mixed.get(2).title.startsWith("2 -")
            && mixed.get(3).title.startsWith("10 -")
            && mixed.get(4).title.equals("intro notes"),
            "v0.26 recommended mixed widths and unnumbered");
        // every sort mode
        Core.Item s1 = mk.apply("banana 2"); s1.dateMs = 300; s1.lastPlayedMs = 50;
        Core.Item s2 = mk.apply("Apple 10"); s2.dateMs = 100; s2.lastPlayedMs = 900;
        Core.Item s3 = mk.apply("cherry 1"); s3.dateMs = 200; s3.playCount = 5;
        List<Core.Item> sm = java.util.Arrays.asList(s1, s2, s3);
        check(Core.sortItems(sm, Core.SORT_TIME_OLD).get(0) == s2
            && Core.sortItems(sm, Core.SORT_TIME_NEW).get(0) == s1
            && Core.sortItems(sm, Core.SORT_TITLE_AZ).get(0) == s2
            && Core.sortItems(sm, Core.SORT_TITLE_ZA).get(0) == s3
            && Core.sortItems(sm, Core.SORT_RECENT).get(0) == s2
            && Core.sortItems(sm, Core.SORT_RECENT).get(1) == s1,
            "v0.26 all sort modes");
        // search ties follow the chosen sort (same-lesson dg before pb)
        check(Core.searchItems(eps, "14", Core.SORT_RECOMMENDED).get(0).title
                .equals("englishpod_0014dg")
            && Core.searchItems(eps, "englishpod", Core.SORT_TITLE_ZA).get(0).title
                .equals("englishpod_0020dg"),
            "v0.26 search results use current sort");
        // range segments by episode number
        List<Core.Item> big2 = new java.util.ArrayList<>();
        for (int n = 365; n >= 1; n--) {
            big2.add(mk.apply(String.format("englishpod_%04ddg", n)));
            big2.add(mk.apply(String.format("englishpod_%04dpb", n)));
        }
        List<Core.Item> bigSorted = Core.sortItems(big2, Core.SORT_RECOMMENDED);
        List<Core.RangeSeg> rsegs = Core.rangeSegments(bigSorted, 40);
        check(rsegs.size() == 10 && rsegs.get(0).label.equals("1~40")
            && rsegs.get(0).startIndex == 0 && rsegs.get(0).count == 80
            && rsegs.get(1).label.equals("41~80") && rsegs.get(1).startIndex == 80
            && rsegs.get(9).label.equals("361~365"),
            "v0.26 range segments by episode number");
        check(bigSorted.get(rsegs.get(1).startIndex).title.equals("englishpod_0041dg"),
            "v0.26 range segment start is first item of the range");
        // range segments fall back to position chunks without numbers
        List<Core.Item> plainItems = new java.util.ArrayList<>();
        for (int n = 0; n < 95; n++) plainItems.add(mk.apply("lesson " + (char) ('a' + n % 26) + (char) ('a' + n / 26)));
        List<Core.RangeSeg> psegs = Core.rangeSegments(
            Core.sortItems(plainItems, Core.SORT_TITLE_AZ), 40);
        check(psegs.size() == 3 && psegs.get(0).label.equals("1~40")
            && psegs.get(2).label.equals("81~95") && psegs.get(2).startIndex == 80,
            "v0.26 range segments by position fallback");
        check(Core.rangeSegments(new java.util.ArrayList<>(), 40).isEmpty()
            && Core.rangeSegments(eps, 40).size() == 1,
            "v0.26 range segments empty/small");
        // lastPlayedMs survives JSON round trip (recent sort data)
        s2.id = "s2";
        check(Core.itemsFromJson(Core.itemsToJson(
            java.util.Arrays.asList(s2))).get(0).lastPlayedMs == 900,
            "v0.26 lastPlayedMs json round trip");

        // v0.27: v0.26 comparator cycle regression. Series-first with an
        // empty-series fallback gave A<B (series), B<C (number), C<A
        // (number) for these three, scrambling TimSort on mixed lists.
        Core.Item cyA = mk.apply("englishpod_0100dg");
        Core.Item cyB = mk.apply("englishpod_B0001pr");
        Core.Item cyC = mk.apply("050. Elementary - X");
        check(Core.compareRecommended(cyB, cyC) < 0
            && Core.compareRecommended(cyC, cyA) < 0
            && Core.compareRecommended(cyB, cyA) < 0
            && Core.compareRecommended(cyA, cyB) > 0
            && Core.compareRecommended(cyA, cyA) == 0,
            "v0.27 comparator is a total order (no cycle)");
        // lesson-number extraction across the user's real formats
        check(Core.itemNumber("englishpod_0014dg") == 14
            && Core.itemNumber("englishpod_B0003pr") == 3
            && Core.itemNumber("001. Elementary - Difficult Customer") == 1
            && Core.itemNumber("1 - Dialogue") == 1
            && Core.itemNumber("englishpod365_0014dg") == 14
            && Core.itemNumber("EnglishPod365 0020rv") == 20
            && Core.itemNumber("intro notes") == -1,
            "v0.27 lesson number extraction ignores series 365");
        // same number, mixed suffixes/prefixes stay adjacent dg<pb<rv<pr
        List<Core.Item> sameLesson = Core.sortItems(java.util.Arrays.asList(
            mk.apply("englishpod_0014rv"), mk.apply("englishpod_B0014pr"),
            mk.apply("englishpod_0015dg"), mk.apply("englishpod_0014pb"),
            mk.apply("014. Elementary - X"), mk.apply("englishpod_0014dg"),
            mk.apply("englishpod_0013rv")), Core.SORT_RECOMMENDED);
        StringBuilder sl = new StringBuilder();
        for (Core.Item it : sameLesson) sl.append(it.title).append('|');
        check(sl.toString().equals(
            "englishpod_0013rv|englishpod_0014dg|englishpod_0014pb|"
            + "englishpod_0014rv|englishpod_B0014pr|014. Elementary - X|"
            + "englishpod_0015dg|"),
            "v0.27 same lesson adjacent dg<pb<rv<pr<plain");
        // full-size simulation: the user's 1094-item Englishpod365
        // (365 lessons x dg/pb/rv minus one), deterministically shuffled
        List<Core.Item> sim = new java.util.ArrayList<>();
        for (int n = 1; n <= 365; n++)
            for (String sfx : new String[]{"dg", "pb", "rv"})
                sim.add(mk.apply(String.format("englishpod_%04d%s", n, sfx)));
        sim.remove(sim.size() - 1);
        java.util.Collections.shuffle(sim, new java.util.Random(42));
        List<Core.Item> simSorted = Core.sortItems(sim, Core.SORT_RECOMMENDED);
        StringBuilder first20 = new StringBuilder();
        for (int i = 0; i < 20; i++)
            first20.append(simSorted.get(i).title).append(' ');
        System.out.println("v0.27 sim first20: " + first20);
        boolean simOk = simSorted.size() == 1094;
        long prevNum = -1; int prevRank = -1;
        java.util.Set<Long> seenNums = new java.util.HashSet<>();
        for (Core.Item it : simSorted) {
            long num = Core.itemNumber(it.title);
            int rank = Core.suffixRank(Core.titleSuffix(it.title));
            if (num < prevNum) simOk = false;               // monotone
            if (num == prevNum && rank < prevRank) simOk = false; // dg<pb<rv
            if (num != prevNum && !seenNums.add(num)) simOk = false; // adjacent
            prevNum = num; prevRank = rank;
        }
        check(simOk, "v0.27 1094-item sim monotone, adjacent, dg<pb<rv");
        check(first20.toString().equals(
            "englishpod_0001dg englishpod_0001pb englishpod_0001rv "
            + "englishpod_0002dg englishpod_0002pb englishpod_0002rv "
            + "englishpod_0003dg englishpod_0003pb englishpod_0003rv "
            + "englishpod_0004dg englishpod_0004pb englishpod_0004rv "
            + "englishpod_0005dg englishpod_0005pb englishpod_0005rv "
            + "englishpod_0006dg englishpod_0006pb englishpod_0006rv "
            + "englishpod_0007dg englishpod_0007pb "),
            "v0.27 sim first 20 in lesson order");
        // mixed library: + B-series pr and video-edition titles
        List<Core.Item> mixSim = new java.util.ArrayList<>(sim);
        for (int n = 1; n <= 365; n += 7)
            mixSim.add(mk.apply(String.format("englishpod_B%04dpr", n)));
        for (int n = 1; n <= 365; n += 11)
            mixSim.add(mk.apply(String.format("%03d. Elementary - Lesson %d", n, n)));
        mixSim.add(mk.apply("intro notes"));
        java.util.Collections.shuffle(mixSim, new java.util.Random(7));
        List<Core.Item> mixSorted = Core.sortItems(mixSim, Core.SORT_RECOMMENDED);
        boolean mixOk = mixSorted.get(mixSorted.size() - 1).title.equals("intro notes");
        prevNum = -1; prevRank = -1; seenNums.clear();
        for (Core.Item it : mixSorted) {
            long num = Core.itemNumber(it.title);
            if (num < 0) continue;
            int rank = Core.suffixRank(Core.titleSuffix(it.title));
            if (num < prevNum) mixOk = false;
            if (num == prevNum && rank < prevRank) mixOk = false;
            if (num != prevNum && !seenNums.add(num)) mixOk = false;
            prevNum = num; prevRank = rank;
        }
        check(mixOk, "v0.27 mixed B/video sim monotone+adjacent, unnumbered last");
        // antisymmetry spot-check over the mixed set (TimSort contract)
        boolean anti = true;
        for (int i = 0; i < mixSorted.size() && anti; i += 37)
            for (int j = 0; j < mixSorted.size(); j += 53) {
                int ab = Integer.signum(Core.compareRecommended(
                    mixSorted.get(i), mixSorted.get(j)));
                int ba = Integer.signum(Core.compareRecommended(
                    mixSorted.get(j), mixSorted.get(i)));
                if (ab != -ba) { anti = false; break; }
            }
        check(anti, "v0.27 comparator antisymmetric");

        // ---- v0.28 subtitle/translation shift + intro-music hallucination ----
        // generation: "The." tight against first real sentence is dropped
        java.util.List<Core.Cue> intro = new java.util.ArrayList<>();
        intro.add(new Core.Cue(0, 600, "The."));
        intro.add(new Core.Cue(800, 4200, "Hello, English learners and welcome to English Pod."));
        intro.add(new Core.Cue(4400, 5800, "My name is Marco."));
        List<Core.Cue> introF = Core.filterTranscriptionCues(intro);
        check(introF.size() == 2 && introF.get(0).text.startsWith("Hello"),
            "v0.28 intro-music The. dropped before translation");
        // edge filler run + outro fragment dropped; greeting kept
        java.util.List<Core.Cue> edge = new java.util.ArrayList<>();
        edge.add(new Core.Cue(0, 500, "Yeah."));
        edge.add(new Core.Cue(700, 4000, "Welcome back to the show everyone today."));
        edge.add(new Core.Cue(4200, 6000, "We have a great lesson for you."));
        edge.add(new Core.Cue(6200, 6800, "The."));
        List<Core.Cue> edgeF = Core.filterTranscriptionCues(edge);
        check(edgeF.size() == 2 && edgeF.get(0).text.startsWith("Welcome"),
            "v0.28 edge filler/outro fragment dropped");
        java.util.List<Core.Cue> greet = new java.util.ArrayList<>();
        greet.add(new Core.Cue(0, 700, "Hello."));
        greet.add(new Core.Cue(900, 4000, "Welcome back to the show everyone today."));
        greet.add(new Core.Cue(4200, 5000, "Okay."));
        check(Core.filterTranscriptionCues(greet).size() == 3,
            "v0.28 greeting/closing kept");
        // real dialogue Yeah. in the middle kept (v0.24 regression)
        check(Core.filterTranscriptionCues(realShort).size() == 4,
            "v0.28 real dialogue Yeah kept");
        // fragment cues are never sent to the translator
        java.util.List<Core.Cue> frag = new java.util.ArrayList<>();
        frag.add(new Core.Cue(0, 500, "The."));
        frag.add(new Core.Cue(700, 3000, "Hello there my friend."));
        check(Core.missingTranslationIndexes(frag).size() == 1
            && Core.missingTranslationIndexes(frag).get(0) == 1,
            "v0.28 fragment cue excluded from translation input");
        // batch reply shifted by one (model skipped The.) is rejected whole
        java.util.List<Core.Cue> bc = new java.util.ArrayList<>();
        bc.add(new Core.Cue(0, 600, "The."));
        bc.add(new Core.Cue(800, 4200, "Hello, English learners and welcome to English Pod."));
        bc.add(new Core.Cue(4400, 5800, "My name is Marco."));
        bc.add(new Core.Cue(6000, 7000, "I'm Amira."));
        java.util.Map<Integer, String> shiftedReply = new java.util.LinkedHashMap<>();
        shiftedReply.put(1, "嗨，英语学习者们，欢迎来到 English Pod。");
        shiftedReply.put(2, "我的名字是 Marco。");
        shiftedReply.put(3, "我的名字是 Amira。");
        java.util.List<Integer> ball = java.util.Arrays.asList(0, 1, 2, 3);
        check(Core.batchLooksShifted(bc, shiftedReply, ball)
            && Core.validateBatchTranslations(bc, shiftedReply, ball).isEmpty(),
            "v0.28 shifted batch rejected, per-sentence fallback");
        // correctly aligned batch passes validation unchanged
        java.util.Map<Integer, String> okReply = new java.util.LinkedHashMap<>();
        okReply.put(2, "嗨，英语学习者们，欢迎来到 English Pod。");
        okReply.put(3, "我的名字是 Marco。");
        okReply.put(4, "我是 Amira。");
        check(!Core.batchLooksShifted(bc, okReply, ball)
            && Core.validateBatchTranslations(bc, okReply, ball).size() == 3,
            "v0.28 aligned batch accepted");
        // saved-subtitle repair: exact screenshot sample (B0001pr)
        java.util.List<Core.Cue> shot = new java.util.ArrayList<>();
        String[][] shotData = {
            {"The.", "嗨，英语学习者们，欢迎来到 English Pod。"},
            {"Hello, English learners and welcome to English Pod.", "我的名字是 Marco。"},
            {"My name is Marco.", "我的名字是 Amira。"},
            {"I'm Amira.", "今天，Amira 和我将为你们带来一堂非常精彩的课程。"}};
        for (int i = 0; i < shotData.length; i++) {
            Core.Cue q = new Core.Cue(i * 3000L, i * 3000L + 2500, shotData[i][0]);
            q.translation = shotData[i][1];
            shot.add(q);
        }
        check(Core.repairShiftedTranslations(shot) && shot.size() == 3
            && shot.get(0).text.startsWith("Hello")
            && shot.get(0).translation.contains("欢迎来到")
            && shot.get(1).translation.equals("我的名字是 Marco。")
            && shot.get(2).translation.equals("我的名字是 Amira。"),
            "v0.28 screenshot sample repaired");
        // normal subtitles: real short first sentence, aligned -> untouched
        java.util.List<Core.Cue> normal = new java.util.ArrayList<>();
        String[][] normalData = {
            {"Yeah.", "是的。"},
            {"Hello, English learners and welcome to English Pod.", "嗨，英语学习者们，欢迎来到 English Pod。"},
            {"My name is Marco.", "我的名字是 Marco。"},
            {"I'm Amira.", "我是 Amira。"}};
        for (int i = 0; i < normalData.length; i++) {
            Core.Cue q = new Core.Cue(i * 3000L, i * 3000L + 2500, normalData[i][0]);
            q.translation = normalData[i][1];
            normal.add(q);
        }
        check(!Core.repairShiftedTranslations(normal) && normal.size() == 4
            && normal.get(0).translation.equals("是的。"),
            "v0.28 normal subtitles untouched");
        // no translations yet -> nothing to repair
        java.util.List<Core.Cue> noZh = new java.util.ArrayList<>(intro);
        check(!Core.repairShiftedTranslations(noZh) && noZh.size() == 3,
            "v0.28 no-translation subtitles untouched");
        // shift only in first batch: later correct cues must stay put
        java.util.List<Core.Cue> batchShift = new java.util.ArrayList<>();
        String[] enLines = {"The.",
            "Hello, English learners and welcome to English Pod.",
            "My name is Marco.", "I'm Amira.",
            "Today we are going to learn about ordering food at a restaurant.",
            "First, let us listen to the dialogue one more time slowly.",
            "Marco wants to order a large pizza with extra cheese on top.",
            "Amira would like a fresh salad and a glass of orange juice.",
            "The waiter writes everything down in his little notebook.",
            "Then he walks back to the kitchen to tell the chef."};
        String[] zhShifted = {"嗨，英语学习者们，欢迎来到 English Pod。",
            "我的名字是 Marco。", "我的名字是 Amira。",
            "今天我们要学习如何在餐厅点餐。",
            "首先，让我们再慢慢听一遍对话。",
            // from here on translations are correct for their own cue
            "首先，让我们再慢慢听一遍对话。",
            "Marco 想点一个加了额外奶酪的大披萨。",
            "Amira 想要一份新鲜沙拉和一杯橙汁。",
            "服务员把一切都记在他的小笔记本上。",
            "然后他走回厨房告诉厨师。"};
        for (int i = 0; i < enLines.length; i++) {
            Core.Cue q = new Core.Cue(i * 3000L, i * 3000L + 2500, enLines[i]);
            q.translation = zhShifted[i];
            batchShift.add(q);
        }
        boolean bsOk = Core.repairShiftedTranslations(batchShift);
        check(bsOk && batchShift.size() == 9
            && batchShift.get(0).translation.contains("欢迎来到")
            && batchShift.get(3).translation.contains("餐厅点餐")
            && batchShift.get(5).text.startsWith("Marco wants")
            && batchShift.get(5).translation.contains("大披萨")
            && batchShift.get(8).translation.contains("告诉厨师"),
            "v0.28 batch-boundary repair keeps later cues aligned");


        // ---- v0.29 missed-sentence rescue + cue timing precision ----
        // synthetic: VAD covered 1-3s and 8-10s; a loud sentence at
        // 4.5-6.5s was swallowed (ring-tight speech) -> rescue finds it,
        // never overlaps covered speech; silence gaps yield nothing
        float[] rescueAudio = new float[16000 * 12];
        for (int i = (int)(4.5*16000); i < (int)(6.5*16000); i++)
            rescueAudio[i] = (i % 2 == 0 ? 0.25f : -0.25f);
        java.util.List<Core.AudioSegment> coveredSegs = new java.util.ArrayList<>();
        coveredSegs.add(new Core.AudioSegment(16000, 48000));
        coveredSegs.add(new Core.AudioSegment(128000, 160000));
        List<Core.AudioSegment> rescueSegs = Core.rescueSegments(rescueAudio, coveredSegs);
        boolean rescueOk = rescueSegs.size() == 1
            && rescueSegs.get(0).startSec() > 4.0 && rescueSegs.get(0).startSec() < 4.6
            && rescueSegs.get(0).endSec() > 6.4 && rescueSegs.get(0).endSec() < 7.0;
        for (Core.AudioSegment rseg : rescueSegs)
            for (Core.AudioSegment cs : coveredSegs)
                if (rseg.startSample < cs.endSample && rseg.endSample > cs.startSample)
                    rescueOk = false;
        check(rescueOk, "v0.29 rescue finds VAD-swallowed sentence, no overlap");
        check(Core.rescueSegments(new float[16000 * 6], coveredSegs).isEmpty()
            && Core.rescueSegments(null, coveredSegs).isEmpty(),
            "v0.29 rescue silence/null yields nothing");
        // rescue gate: complete sentence kept; ring/music filler rejected;
        // duplicate of existing rejected; implausible rate rejected
        java.util.List<Core.Cue> existingCues = new java.util.ArrayList<>();
        existingCues.add(new Core.Cue(1000, 3000, "Daniel speaking, how can I help you?"));
        existingCues.add(new Core.Cue(8000, 10000, "Hi, Daniel, Julie here."));
        java.util.List<Core.Cue> rescueRaw = new java.util.ArrayList<>();
        rescueRaw.add(new Core.Cue(4500, 6500, "Oh, hi Julie, what is wrong?"));
        rescueRaw.add(new Core.Cue(3500, 3900, "The."));       // ring hallucination
        rescueRaw.add(new Core.Cue(7000, 7400, "Yeah."));      // music hallucination
        rescueRaw.add(new Core.Cue(8100, 9900, "Hi, Daniel, Julie here.")); // dup
        rescueRaw.add(new Core.Cue(10500, 10800,
            "This sentence is spoken far too fast to be real speech at all."));
        List<Core.Cue> accepted = Core.acceptRescueCues(rescueRaw, existingCues);
        check(accepted.size() == 1
            && accepted.get(0).text.equals("Oh, hi Julie, what is wrong?"),
            "v0.29 rescue gate keeps complete sentence, rejects filler/dup/fast");
        List<Core.Cue> mergedRescue = Core.mergeRescueCues(existingCues, accepted);
        check(mergedRescue.size() == 3
            && mergedRescue.get(1).text.startsWith("Oh, hi Julie")
            && mergedRescue.get(0).endMs <= mergedRescue.get(1).startMs
            && mergedRescue.get(1).endMs <= mergedRescue.get(2).startMs,
            "v0.29 rescue cue merged in timeline order");
        // hallucination filter no longer eats real speech (v0.29 relax):
        // isolated complete sentence kept, fast 200ms Yeah kept,
        // filler with 3s phone pauses kept; footsteps cluster still drops
        java.util.List<Core.Cue> isolatedReal = new java.util.ArrayList<>();
        isolatedReal.add(new Core.Cue(0, 2000, "Hello, Daniel speaking."));
        isolatedReal.add(new Core.Cue(6000, 8500, "Actually, I am feeling quite ill today."));
        isolatedReal.add(new Core.Cue(13000, 15000, "Oh, I am sorry to hear that."));
        check(Core.filterHallucinationCues(isolatedReal).size() == 3,
            "v0.29 isolated complete sentences never filtered");
        java.util.List<Core.Cue> fastAnswer = new java.util.ArrayList<>();
        fastAnswer.add(new Core.Cue(0, 2000, "Are you ready to order now?"));
        fastAnswer.add(new Core.Cue(5000, 5200, "Yeah."));
        fastAnswer.add(new Core.Cue(8200, 10500, "I will have the soup, please."));
        check(Core.filterHallucinationCues(fastAnswer).size() == 3,
            "v0.29 fast short answer with phone pauses kept");
        // VAD normalize: 150ms short answer span kept, 300ms onset pad
        java.util.List<long[]> shortSpan = new java.util.ArrayList<>();
        shortSpan.add(new long[]{32000, 34400}); // 2.0-2.15s
        List<Core.AudioSegment> shortSegs = Core.normalizeVadSegments(shortSpan, 160000);
        check(shortSegs.size() == 1
            && Math.abs(shortSegs.get(0).startSec() - 1.7) < 0.01,
            "v0.29 vad short span kept with 300ms onset pad");
        // energy fallback: quiet speech alone still segmented
        float[] quieter = new float[16000 * 4];
        for (int i = 16000; i < 16000 * 3; i++) quieter[i] = (i % 2 == 0 ? 0.012f : -0.012f);
        check(Core.segmentAudio(quieter).size() == 1,
            "v0.29 energy fallback quieter speech detected");
        // token cue end capped when durations missing (no pause tail)
        List<Core.Cue> capEnd = Core.cuesFromTokens(
            new String[]{"▁Hello", "▁there", ".", "▁Next", "▁sentence", "▁here", "."},
            new float[]{1.0f, 1.4f, 1.8f, 4.0f, 4.4f, 4.8f, 5.2f}, null, 0, 8.0, "");
        check(capEnd.size() == 2 && capEnd.get(0).startMs == 650
            && capEnd.get(0).endMs == 2200 && capEnd.get(1).startMs == 3650,
            "v0.29 token cue lead-in start + capped end, no pause tail");
        // cloud word timestamps: start aligns to first word minus lead-in
        String wordJson = "{\"text\":\"Hello Daniel speaking. How can I help you?\","
            + "\"segments\":[{\"start\":0.0,\"end\":6.0,"
            + "\"text\":\" Hello Daniel speaking. How can I help you?\"}],"
            + "\"words\":[{\"word\":\"Hello\",\"start\":1.0,\"end\":1.4},"
            + "{\"word\":\"Daniel\",\"start\":1.5,\"end\":1.9},"
            + "{\"word\":\"speaking.\",\"start\":2.0,\"end\":2.6},"
            + "{\"word\":\"How\",\"start\":3.5,\"end\":3.8},"
            + "{\"word\":\"can\",\"start\":3.9,\"end\":4.1},"
            + "{\"word\":\"I\",\"start\":4.2,\"end\":4.3},"
            + "{\"word\":\"help\",\"start\":4.4,\"end\":4.7},"
            + "{\"word\":\"you?\",\"start\":4.8,\"end\":5.1}]}";
        Core.TranscriptionResult wordR = Core.parseTranscriptionResult(wordJson, 6000);
        check(wordR.cues.size() == 2 && wordR.cues.get(0).startMs == 650
            && wordR.cues.get(0).endMs == 2600
            && wordR.cues.get(1).startMs == 3150
            && wordR.cues.get(1).text.equals("How can I help you?"),
            "v0.29 cloud word timestamps align cue starts to first word");
        check(Core.wantsWordTimestamps("https://api.groq.com/openai/v1", "whisper-large-v3-turbo")
            && Core.wantsWordTimestamps("https://example.com/v1", "whisper-1")
            && !Core.wantsWordTimestamps(Core.SILICONFLOW_BASE, "FunAudioLLM/SenseVoiceSmall")
            && !Core.wantsWordTimestamps(null, null),
            "v0.29 word timestamps only for groq/whisper");

        // v0.30 OPUS-MT offline translation: model state/urls/sha
        check("ready".equals(Core.mtModelState(Core.MT_ENCODER_BYTES,
                Core.MT_DECODER_BYTES, Core.MT_TOKENIZER_BYTES, 0))
            && "missing".equals(Core.mtModelState(0, 0, 0, 0))
            && "partial".equals(Core.mtModelState(0, 0, Core.MT_TOKENIZER_BYTES, 100))
            && "corrupt".equals(Core.mtModelState(123, Core.MT_DECODER_BYTES,
                Core.MT_TOKENIZER_BYTES, 0)),
            "v0.30 mt model state");
        check(Core.mtDownloadUrls(Core.MT_ENCODER_FILE)[0].contains(
                "hf-mirror.com/Xenova/opus-mt-en-zh/resolve/main/onnx/encoder")
            && Core.mtDownloadUrls(Core.MT_TOKENIZER_FILE)[1].contains(
                "huggingface.co/Xenova/opus-mt-en-zh/resolve/main/tokenizer.json")
            && Core.mtExpectedBytes(Core.MT_DECODER_FILE) == 59842102L
            && Core.mtSha256Ok(Core.MT_ENCODER_SHA256.toUpperCase(), Core.MT_ENCODER_FILE)
            && !Core.mtSha256Ok("00", Core.MT_ENCODER_FILE),
            "v0.30 mt download urls/bytes/sha");
        // tokenizer: synthetic unigram vocab (index=id), Viterbi + decode
        StringBuilder tj = new StringBuilder("{\"model\":{\"vocab\":[");
        tj.append("[\"</s>\",0.0],[\"<unk>\",0.0]");
        String[] fake = {"\u2581hello", "\u2581world", "\u2581\u4f60\u597d", "\u4e16\u754c", ".", "\u3002"};
        for (int i = 0; i < 1200; i++) {
            String p = i < fake.length ? fake[i] : "x" + i;
            tj.append(",[\"").append(p).append("\",-1.0]");
        }
        tj.append("]}}");
        Core.MtTokenizer mtTok = new Core.MtTokenizer(tj.toString());
        int[] mtIds = mtTok.encode("hello world.");
        check(mtTok.vocabSize() == 1202 && mtIds.length == 4
            && mtIds[0] == 2 && mtIds[1] == 3 && mtIds[2] == 6 && mtIds[3] == 0,
            "v0.30 mt tokenizer encode viterbi+eos");
        check("\u4f60\u597d\u4e16\u754c\u3002".equals(mtTok.decode(new int[]{4, 5, 7, 0})),
            "v0.30 mt tokenizer decode");
        check(Core.cleanMtOutput(" \u5927\u5bb6\u597d,\u82f1\u8bed\u5b66\u751f \u6b22\u8fce\u6765\u5230\u82f1\u8bed\u6ce2\u5fb7")
                .equals("\u5927\u5bb6\u597d\uff0c\u82f1\u8bed\u5b66\u751f\u6b22\u8fce\u6765\u5230\u82f1\u8bed\u6ce2\u5fb7"),
            "v0.30 mt output cleanup fullwidth punct");
        check("a\\nb\\\\c".equals(Core.mtEscapeLine("a\nb\\c"))
            && "a\nb\\c".equals(Core.mtUnescapeLine(Core.mtEscapeLine("a\nb\\c"))),
            "v0.30 mt job line escape roundtrip");
        check(Core.mtMaxTargetLen(10) == 32 && Core.mtMaxTargetLen(200) == 160
            && Core.mtMaxTargetLen(1) == 16,
            "v0.30 mt max target len guard");

        // v0.31 embedded cover art: cache key / plan / negative cache / sample
        String ck1 = Core.coverCacheKey("it1", 111, "", 838700);
        check(ck1.equals(Core.coverCacheKey("it1", 111, "", 838700))
            && ck1.length() == 32
            && !ck1.equals(Core.coverCacheKey("it1", 111, "/data/media/bd_111_x.mp3", 838700))
            && !ck1.equals(Core.coverCacheKey("it2", 111, "", 838700)),
            "v0.31 cover cache key stable, changes with source");
        check("local".equals(Core.coverPlan(true, true, 111))
            && "cloud".equals(Core.coverPlan(false, true, 111))
            && "none".equals(Core.coverPlan(false, true, 0))
            && "none".equals(Core.coverPlan(false, false, 0)),
            "v0.31 cover plan local/cloud/none");
        long now31 = 1_800_000_000_000L;
        check(Core.coverRetryDue(0, now31)
            && !Core.coverRetryDue(now31 - 3600_000L, now31)
            && Core.coverRetryDue(now31 - Core.COVER_RETRY_MS, now31),
            "v0.31 cover negative cache retry after 3 days");
        check(Core.coverSampleSize(1600, 1600, 200) == 8
            && Core.coverSampleSize(300, 200, 200) == 1
            && Core.coverSampleSize(0, 0, 200) == 1,
            "v0.31 cover decode sample size");
        // Baidu thumbs: prefer url3, fall back gracefully
        check("https://t/3.jpg".equals(Core.parseBaiduThumb(
                "{\"errno\":0,\"list\":[{\"fs_id\":1,\"thumbs\":{\"url1\":\"https://t/1.jpg\","
                + "\"url3\":\"https://t/3.jpg\"}}]}"))
            && "https://t/1.jpg".equals(Core.parseBaiduThumb(
                "{\"list\":[{\"thumbs\":{\"url1\":\"https://t/1.jpg\"}}]}"))
            && Core.parseBaiduThumb("{\"list\":[{\"fs_id\":1}]}").isEmpty()
            && Core.parseBaiduThumb("").isEmpty(),
            "v0.31 baidu thumb parse");
        // ID3v2.3 APIC in a file head (englishpod-style mp3)
        byte[] jpeg = new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0,
            0, 16, 'J', 'F', 'I', 'F', 0, 1, 2, 3, (byte) 0xFF, (byte) 0xD9};
        java.io.ByteArrayOutputStream apic = new java.io.ByteArrayOutputStream();
        apic.write(0); // latin1
        apic.write("image/jpeg".getBytes("ISO-8859-1")); apic.write(0);
        apic.write(3); // front cover
        apic.write(0); // empty description
        apic.write(jpeg);
        byte[] apicBody = apic.toByteArray();
        java.io.ByteArrayOutputStream id3 = new java.io.ByteArrayOutputStream();
        id3.write("ID3".getBytes("ISO-8859-1")); id3.write(3); id3.write(0); id3.write(0);
        int tagBody = 10 + apicBody.length;
        id3.write((tagBody >> 21) & 0x7F); id3.write((tagBody >> 14) & 0x7F);
        id3.write((tagBody >> 7) & 0x7F); id3.write(tagBody & 0x7F);
        id3.write("APIC".getBytes("ISO-8859-1"));
        id3.write((apicBody.length >> 24) & 0xFF); id3.write((apicBody.length >> 16) & 0xFF);
        id3.write((apicBody.length >> 8) & 0xFF); id3.write(apicBody.length & 0xFF);
        id3.write(0); id3.write(0);
        id3.write(apicBody);
        id3.write(new byte[64]); // audio frames after the tag
        byte[] head31 = id3.toByteArray();
        byte[] got31 = Core.parseId3Cover(head31);
        check(got31 != null && got31.length == jpeg.length
            && Core.isImageBytes(got31) && Core.id3TagSize(head31) == 10 + tagBody,
            "v0.31 id3v2.3 APIC cover from head");
        // truncated head (APIC not fully inside) -> null, caller fetches more
        byte[] trunc = java.util.Arrays.copyOf(head31, 24);
        check(Core.parseId3Cover(trunc) == null
            && Core.id3TagSize(trunc) == 10 + tagBody,
            "v0.31 id3 truncated head defers");
        // ID3v2.4 syncsafe frame size + UTF-16 description
        java.io.ByteArrayOutputStream apic4 = new java.io.ByteArrayOutputStream();
        apic4.write(1); // UTF-16
        apic4.write("image/png".getBytes("ISO-8859-1")); apic4.write(0);
        apic4.write(3);
        apic4.write(0xFF); apic4.write(0xFE); apic4.write('c'); apic4.write(0);
        apic4.write(0); apic4.write(0);
        byte[] png = new byte[]{(byte) 0x89, 'P', 'N', 'G', 13, 10, 26, 10, 0, 0, 0, 13};
        apic4.write(png);
        byte[] apic4Body = apic4.toByteArray();
        java.io.ByteArrayOutputStream id34 = new java.io.ByteArrayOutputStream();
        id34.write("ID3".getBytes("ISO-8859-1")); id34.write(4); id34.write(0); id34.write(0);
        int tagBody4 = 10 + apic4Body.length;
        id34.write((tagBody4 >> 21) & 0x7F); id34.write((tagBody4 >> 14) & 0x7F);
        id34.write((tagBody4 >> 7) & 0x7F); id34.write(tagBody4 & 0x7F);
        id34.write("APIC".getBytes("ISO-8859-1"));
        id34.write((apic4Body.length >> 21) & 0x7F); id34.write((apic4Body.length >> 14) & 0x7F);
        id34.write((apic4Body.length >> 7) & 0x7F); id34.write(apic4Body.length & 0x7F);
        id34.write(0); id34.write(0);
        id34.write(apic4Body);
        byte[] got34 = Core.parseId3Cover(id34.toByteArray());
        check(got34 != null && got34.length == png.length && Core.isImageBytes(got34),
            "v0.31 id3v2.4 APIC utf16 description");
        check(Core.parseId3Cover(new byte[32]) == null
            && Core.parseHeadCover(null) == null
            && !Core.isImageBytes(new byte[16]),
            "v0.31 cover parsers reject garbage");
        // MP4/M4A covr atom in head
        java.io.ByteArrayOutputStream mp4 = new java.io.ByteArrayOutputStream();
        mp4.write(new byte[]{0, 0, 0, 24}); mp4.write("ftyp".getBytes("ISO-8859-1"));
        mp4.write("M4A ".getBytes("ISO-8859-1")); mp4.write(new byte[12]);
        int dataSize = 16 + jpeg.length;
        int covrSize = 8 + dataSize;
        mp4.write((covrSize >> 24) & 0xFF); mp4.write((covrSize >> 16) & 0xFF);
        mp4.write((covrSize >> 8) & 0xFF); mp4.write(covrSize & 0xFF);
        mp4.write("covr".getBytes("ISO-8859-1"));
        mp4.write((dataSize >> 24) & 0xFF); mp4.write((dataSize >> 16) & 0xFF);
        mp4.write((dataSize >> 8) & 0xFF); mp4.write(dataSize & 0xFF);
        mp4.write("data".getBytes("ISO-8859-1"));
        mp4.write(new byte[]{0, 0, 0, 13, 0, 0, 0, 0}); // type=jpeg + locale
        mp4.write(jpeg);
        byte[] gotMp4 = Core.parseMp4Cover(mp4.toByteArray());
        check(gotMp4 != null && gotMp4.length == jpeg.length
            && Core.parseHeadCover(mp4.toByteArray()) != null,
            "v0.31 mp4 covr cover from head");

        // v0.33 manual cover refresh: eligibility / head window / summary
        check(Core.canRefreshCover("it1", true, false, 0)
            && Core.canRefreshCover("it1", false, true, 111)
            && !Core.canRefreshCover("sample", true, true, 111)
            && !Core.canRefreshCover("it1", false, true, 0)
            && !Core.canRefreshCover(null, true, true, 111),
            "v0.33 cover refresh eligibility");
        check(Core.coverHeadWindow(0, 0, false) == Core.COVER_HEAD_BYTES
            && Core.coverHeadWindow(1, 900 * 1024, false) == 900 * 1024
            && Core.coverHeadWindow(1, 5 * 1024 * 1024, true) == Core.COVER_HEAD_MAX_BYTES
            && Core.coverHeadWindow(1, 0, true) == Core.COVER_HEAD_MAX_BYTES
            && Core.coverHeadWindow(1, 0, false) == Core.COVER_HEAD_BYTES,
            "v0.33 cover refresh head window escalation capped");
        check(Core.coverRefreshSummary(3, 2, 1, false)
                .equals("\u5237\u65b0\u5c01\u9762\u5b8c\u6210\uff1a\u6210\u529f 3 \u7bc7\uff0c\u65e0\u5185\u7f6e\u5c01\u9762 2 \u7bc7\uff0c\u83b7\u53d6\u5931\u8d25 1 \u7bc7\uff08\u7a0d\u540e\u518d\u8bd5\uff09")
            && Core.coverRefreshSummary(1, 0, 0, true).contains("\u5df2\u53d6\u6d88"),
            "v0.33 cover refresh summary counts");
        check(Core.COVER_OK == 1 && Core.COVER_NONE == 0 && Core.COVER_FAILED == -1,
            "v0.33 cover refresh outcome codes distinct");


        // v0.34 single-cue fix: clip range / replace / edit / split / merge
        {
            java.util.List<Core.Cue> cs = new java.util.ArrayList<>();
            cs.add(new Core.Cue(1000, 4000, "Hello, everyone, and welcome to English Po."));
            cs.get(0).translation = "old";
            cs.add(new Core.Cue(6000, 9000, "My name is Marco."));
            long[] clip = Core.cueClipRange(cs, 0, 500, 60000);
            check(clip[0] == 500 && clip[1] == 4500,
                "v0.34 clip widens cue by 0.5s each side");
            long[] clip2 = Core.cueClipRange(cs, 1, 500, 60000);
            check(clip2[0] == 5500 && clip2[1] == 9500,
                "v0.34 clip pad stops before neighbour speech");
            // re-recognized single sentence replaces truncated cue, zh cleared
            java.util.List<Core.Cue> recA = new java.util.ArrayList<>();
            recA.add(new Core.Cue(600, 3600,
                "Hello, everyone, and welcome to English Pod."));
            java.util.List<Core.Cue> segA =
                Core.replaceCueWithRecognized(cs, 0, recA, clip[0]);
            check(segA != null && segA.size() == 1 && cs.size() == 2
                && cs.get(0).text.endsWith("English Pod.")
                && cs.get(0).translation.isEmpty()
                && cs.get(0).startMs >= 500 && cs.get(0).endMs <= 6000,
                "v0.34 re-recognize replaces truncated cue, clears old zh");
            // merged multi-sentence cue splits back apart inside its span
            java.util.List<Core.Cue> merged = new java.util.ArrayList<>();
            merged.add(new Core.Cue(0, 2000, "Before."));
            merged.add(new Core.Cue(2000, 12000,
                "Hey Amira, how are you today, I'm doing great, "
                + "What about you, I'm doing pretty good,"));
            merged.add(new Core.Cue(13000, 15000, "After."));
            java.util.List<Core.Cue> recB = new java.util.ArrayList<>();
            recB.add(new Core.Cue(500, 10500,
                "Hey Amira, how are you today? I'm doing great. "
                + "What about you? I'm doing pretty good."));
            java.util.List<Core.Cue> segB =
                Core.replaceCueWithRecognized(merged, 1, recB, 1500);
            boolean mono34 = true;
            for (int i = 1; i < merged.size(); i++)
                if (merged.get(i).startMs < merged.get(i - 1).endMs) mono34 = false;
            check(segB != null && segB.size() >= 2 && mono34
                && merged.get(1).startMs >= 2000
                && merged.get(merged.size() - 2).endMs <= 13000,
                "v0.34 merged cue re-recognition splits, times stay in span");
            // empty recognition keeps original
            int before = merged.size();
            check(Core.replaceCueWithRecognized(merged, 1,
                    new java.util.ArrayList<>(), 0) == null
                && merged.size() == before,
                "v0.34 empty recognition keeps original cue");
            // manual edit / split / merge
            check(Core.editCue(cs, 0, "Hello, everyone.", "大家好。")
                && cs.get(0).text.equals("Hello, everyone.")
                && !Core.editCue(cs, 0, "  ", "x"),
                "v0.34 manual edit saves en+zh, rejects empty en");
            check(Core.splitCue(cs, 1, "My name", "我的名字", "is Marco.", "是马可。")
                && cs.size() == 3 && cs.get(1).endMs == cs.get(2).startMs
                && cs.get(2).endMs == 9000,
                "v0.34 split divides span by word count");
            check(Core.mergeCueWithNext(cs, 1) && cs.size() == 2
                && cs.get(1).text.equals("My name is Marco.")
                && cs.get(1).endMs == 9000,
                "v0.34 merge with next joins text and span");
            int at = Core.suggestSplitIndex(
                "Hey Amira, how are you today? I'm doing great.");
            check(at > 0 && "Hey Amira, how are you today?"
                    .equals("Hey Amira, how are you today? I'm doing great."
                        .substring(0, at).trim()),
                "v0.34 split suggestion at sentence boundary");
        }

        // v0.35: fix-menu labels model (v0.34 dialog showed no items)
        {
            String[] off = Core.cueFixMenuLabels(true, true);
            String[] cloudLast = Core.cueFixMenuLabels(false, false);
            check(off.length == 5 && cloudLast.length == 5
                && off[0].contains("重新识别本句") && off[0].contains("离线")
                && cloudLast[0].contains("云端 AI")
                && off[1].contains("手动修正") && off[2].contains("重新翻译本句")
                && off[3].contains("拆分本句") && off[4].equals("⇥ 合并下一句")
                && cloudLast[4].contains("已是最后一句"),
                "v0.35 cue fix menu has all five actions");
            boolean allNamed = true;
            for (String l : off) if (l == null || l.trim().isEmpty()) allNamed = false;
            check(allNamed, "v0.35 cue fix menu labels non-empty");
        }

        // v0.38: 解析/✎ geometric hit test (blank area must play cue).
        // Glyph rects like a short translation line: 解析 [100,10,140,34],
        // ✎ [148,10,164,34], tolerance 2.
        {
            float[][] analyze = {{100, 10, 140, 34}};
            float[][] edit = {{148, 10, 164, 34}};
            check(Core.cueActionHit(120, 22, analyze, edit, 2) == 1,
                "v0.38 tap on 解析 glyphs = analyze");
            check(Core.cueActionHit(156, 22, analyze, edit, 2) == 2,
                "v0.38 tap on pencil glyph = fix menu");
            check(Core.cueActionHit(400, 22, analyze, edit, 2) == 0,
                "v0.38 blank right of line end = play (was fix menu)");
            check(Core.cueActionHit(142, 22, analyze, edit, 2) == 1
                && Core.cueActionHit(144, 22, analyze, edit, 2) == 0
                && Core.cueActionHit(146, 22, analyze, edit, 2) == 2,
                "v0.38 gap between 解析 and pencil beyond tol = play");
            check(Core.cueActionHit(156, 60, analyze, edit, 2) == 0
                && Core.cueActionHit(60, 22, analyze, edit, 2) == 0,
                "v0.38 blank below/left of suffix = play");
            // wrapped suffix: 解析 end of line 1, ✎ start of line 2
            float[][] aWrap = {{300, 10, 340, 34}};
            float[][] eWrap = {{0, 40, 16, 64}};
            check(Core.cueActionHit(8, 52, aWrap, eWrap, 2) == 2
                && Core.cueActionHit(200, 52, aWrap, eWrap, 2) == 0,
                "v0.38 wrapped suffix segments hit, blank plays");
        }

        // v0.39: shadowing word alignment + score
        {
            Core.ShadowScore perfect = Core.scoreShadowing(
                "My name is Marco.", "my name is marco", 2000, 2100);
            check(perfect.score == 100 && perfect.correct == 4
                && perfect.words.size() == 4,
                "v0.39 shadow perfect read scores 100");
            Core.ShadowScore sub = Core.scoreShadowing(
                "Hello everyone and welcome to English Pod",
                "hello everyone and welcome to english po", 0, 0);
            check(sub.correct == 6 && sub.words.get(6).status == 1
                && "po".equals(sub.words.get(6).hyp)
                && sub.score < 100 && sub.score >= 70,
                "v0.39 shadow substituted word marked, partial score");
            Core.ShadowScore miss39 = Core.scoreShadowing(
                "I am doing pretty good today",
                "i am doing good today extra", 0, 0);
            boolean hasMiss = false, hasExtra = false;
            for (Core.ShadowWord w : miss39.words) {
                if (w.status == 2 && "pretty".equals(w.ref)) hasMiss = true;
                if (w.status == 3 && "extra".equals(w.hyp)) hasExtra = true;
            }
            check(hasMiss && hasExtra && miss39.correct == 5,
                "v0.39 shadow missed + extra words aligned");
            Core.ShadowScore empty = Core.scoreShadowing(
                "Hello there", "", 1000, 1000);
            check(empty.score == 0 && empty.correct == 0
                && empty.words.size() == 2,
                "v0.39 shadow silence scores 0, all missed");
            Core.ShadowScore slow39 = Core.scoreShadowing(
                "one two three four five six",
                "one two three four five six", 2000, 6000);
            check(slow39.accuracy == 100 && slow39.fluency < 50
                && slow39.score < 100,
                "v0.39 shadow slow pace lowers fluency only");
            Core.ShadowScore punct = Core.scoreShadowing(
                "I'm Amira, how are you?",
                "i'm amira how are you", 0, 0);
            check(punct.correct == 5 && punct.score == 100,
                "v0.39 shadow punctuation/case ignored");
        }

        System.out.println("ALL TESTS PASSED");
    }
}
