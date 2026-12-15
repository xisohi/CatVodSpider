import com.github.catvod.spider.MaiTian;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;

public class MaiTianTest {
    static void cut(String tag, String s, int n) {
        System.out.println("== " + tag + " len=" + (s == null ? -1 : s.length()));
        if (s == null) return;
        System.out.println(s.length() > n ? s.substring(0, n) + " ..." : s);
    }

    public static void main(String[] args) {
        try {
            MaiTian spider = new MaiTian();
            String home = spider.homeContent(true);
            cut("HOME", home, 500);
            try {
                JSONArray cls = new JSONObject(home).optJSONArray("class");
                System.out.println("classes=" + (cls == null ? 0 : cls.length()));
            } catch (Exception ignored) {
            }
            cut("VIDEO", spider.homeVideoContent(), 400);
            cut("CAT", spider.categoryContent("1", "1", true, new HashMap<String, String>()), 400);
            String search = spider.searchContent("飞驰人生", false);
            cut("SEARCH", search, 400);

            // 电影
            String detail = spider.detailContent(new ArrayList<String>() {{ add("217294"); }});
            cut("DETAIL-MOVIE", detail, 900);
            JSONObject vod = new JSONObject(detail).getJSONArray("list").getJSONObject(0);
            System.out.println("from=" + vod.optString("vod_play_from"));
            System.out.println("year=" + vod.optString("vod_year") + " area=" + vod.optString("vod_area"));
            System.out.println("actor=" + vod.optString("vod_actor"));
            System.out.println("director=" + vod.optString("vod_director"));
            System.out.println("pic=" + vod.optString("vod_pic"));
            System.out.println("remarks=" + vod.optString("vod_remarks"));
            System.out.println("content=" + vod.optString("vod_content"));

            String[] groups = vod.optString("vod_play_url").split("\\$\\$\\$");
            String[] flags = vod.optString("vod_play_from").split("\\$\\$\\$");
            for (int i = 0; i < groups.length; i++) {
                String[] eps = groups[i].split("#");
                System.out.println("line" + i + " " + flags[i] + " eps=" + eps.length + " ep0=" + eps[0]);
            }
            for (int i = 0; i < groups.length; i++) {
                String ep = groups[i].split("#")[0];
                String id = ep.substring(ep.indexOf('$') + 1);
                cut("PLAY-" + flags[i], spider.playerContent(flags[i], id, new ArrayList<String>()), 300);
            }

            // 剧集
            String tv = spider.detailContent(new ArrayList<String>() {{ add("209361"); }});
            JSONObject tvVod = new JSONObject(tv).getJSONArray("list").getJSONObject(0);
            System.out.println("\nTV from=" + tvVod.optString("vod_play_from"));
            String[] tvGroups = tvVod.optString("vod_play_url").split("\\$\\$\\$");
            String[] tvFlags = tvVod.optString("vod_play_from").split("\\$\\$\\$");
            for (int i = 0; i < tvGroups.length; i++) {
                String[] eps = tvGroups[i].split("#");
                System.out.println("TVline" + i + " " + tvFlags[i] + " eps=" + eps.length + " ep0=" + eps[0]);
            }
            if (tvGroups.length > 0) {
                String ep = tvGroups[0].split("#")[0];
                String id = ep.substring(ep.indexOf('$') + 1);
                cut("PLAY-TV0", spider.playerContent(tvFlags[0], id, new ArrayList<String>()), 300);
            }
            System.out.println("DONE");
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
