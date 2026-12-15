import com.github.catvod.spider.DiDuan;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;

public class DiDuanTest {
    static void cut(String tag, String s) {
        System.out.println("== " + tag + " len=" + (s == null ? -1 : s.length()));
        if (s == null) return;
        System.out.println(s.length() > 600 ? s.substring(0, 600) + " ..." : s);
    }

    public static void main(String[] args) {
        try {
            DiDuan spider = new DiDuan();
            cut("HOME", spider.homeContent(true));
            cut("VIDEO", spider.homeVideoContent());
            cut("CAT", spider.categoryContent("1", "1", true, new HashMap<String, String>()));
            cut("SEARCH", spider.searchContent("沙丘", false));

            String detail = spider.detailContent(new ArrayList<String>() {{
                add("151341");
            }});
            cut("DETAIL", detail);

            JSONObject vod = new JSONObject(detail).getJSONArray("list").getJSONObject(0);
            System.out.println("from=" + vod.optString("vod_play_from"));
            System.out.println("year=" + vod.optString("vod_year") + " area=" + vod.optString("vod_area"));
            System.out.println("actor=" + vod.optString("vod_actor") + " director=" + vod.optString("vod_director"));
            System.out.println("content=" + vod.optString("vod_content"));
            String urls = vod.optString("vod_play_url");
            String[] groups = urls.split("\\$\\$\\$");
            for (int i = 0; i < groups.length; i++) {
                String[] eps = groups[i].split("#");
                System.out.println("line" + i + " eps=" + eps.length + " ep0=" + eps[0]);
            }
            String flags = vod.optString("vod_play_from");
            String[] flagArr = flags.split("\\$\\$\\$");
            for (int i = 0; i < groups.length && i < 2; i++) {
                String ep = groups[i].split("#")[0];
                String id = ep.substring(ep.indexOf('$') + 1);
                cut("PLAY" + i, spider.playerContent(flagArr[i], id, new ArrayList<String>()));
            }
            System.out.println("DONE");
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }
}
