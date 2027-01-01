package com.collect.ai.rag.config;

import java.util.List;
import java.util.ArrayList;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 音乐自动生成任务的创作选项池（主题/情绪/风格）：镜像前端 AiMusic.vue 的
 * MUSIC_THEME_GROUPS / MUSIC_MOOD_GROUPS / MUSIC_STYLE_GROUPS，供任务触发时解析「随机」/多选选项。
 *
 * <p>注意：这些列表与前端常量是两份镜像，新增/调整选项时请两端同步维护，
 * 否则「随机」可能选中前端下拉中不存在的选项。</p>
 */
public final class MusicCreativeOptions {

    /** 「随机」选项的哨兵值：任务字段存该值时，触发时从对应选项池随机挑选一个 */
    public static final String RANDOM = "__random__";

    /** 歌曲主题选项池（镜像前端 MUSIC_THEME_GROUPS） */
    public static final List<String> THEMES = List.of(
            "爱情", "失恋", "暗恋", "表白", "亲情", "友情", "思念",
            "青春", "校园", "毕业", "梦想", "励志", "坚持", "成长",
            "家乡", "童年", "旅行", "日常", "节日", "美食", "宠物",
            "自然", "季节", "雨天", "雪夜", "山海", "星空", "田园",
            "家国", "人生", "时间", "江湖", "神话传说", "诗意", "祝福");

    /** 歌曲情绪选项池（镜像前端 MUSIC_MOOD_GROUPS） */
    public static final List<String> MOODS = List.of(
            "欢快", "轻快", "希望", "浪漫", "温暖", "治愈",
            "平静", "舒缓", "空灵", "慵懒", "安宁", "温柔",
            "忧郁", "怀旧", "惆怅", "遗憾", "孤独", "失落",
            "激情", "热血", "史诗", "燃", "暗黑", "叛逆");

    /** 音乐风格选项池（镜像前端 MUSIC_STYLE_GROUPS） */
    public static final List<String> STYLES = List.of(
            "流行 Pop", "说唱 Rap", "嘻哈 Hip-Hop", "R&B", "灵魂乐 Soul", "放克 Funk",
            "摇滚 Rock", "朋克 Punk", "金属 Metal",
            "电子 Electronic", "舞曲 Dance/EDM", "氛围 Ambient", "新世纪 New Age",
            "爵士 Jazz", "蓝调 Blues", "古典 Classical", "歌剧 Opera",
            "民谣 Folk", "乡村 Country",
            "雷鬼 Reggae", "拉丁 Latin", "波萨诺瓦 Bossa Nova", "探戈 Tango",
            "古风 Chinese ancient style", "国风 Chinese style", "民族 Chinese ethnic folk", "戏曲 Chinese opera",
            "轻音乐 Easy Listening", "影视游戏原声 Soundtrack", "儿童 Children");

    private MusicCreativeOptions() {
    }

    /**
     * 解析创作选项值：{@link #RANDOM} 哨兵从选项池随机挑一个；
     * 多选值（「、」连接，与乐器字段同约定）从所选选项随机挑一个；
     * 单值/空原样返回。选项池为空时随机返回 null（避免把哨兵值传给 AI）。
     */
    public static String resolveOne(String value, List<String> pool) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        if (RANDOM.equals(trimmed)) {
            if (pool == null || pool.isEmpty()) {
                return null;
            }
            return pool.get(ThreadLocalRandom.current().nextInt(pool.size()));
        }
        if (!trimmed.contains("、")) {
            return trimmed;
        }
        List<String> options = new ArrayList<>();
        for (String option : trimmed.split("、")) {
            String item = option.trim();
            if (!item.isEmpty()) {
                options.add(item);
            }
        }
        if (options.isEmpty()) {
            return trimmed;
        }
        return options.get(ThreadLocalRandom.current().nextInt(options.size()));
    }
}
