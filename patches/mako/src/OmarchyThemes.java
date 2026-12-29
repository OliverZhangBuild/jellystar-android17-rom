import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.widget.RadioButton;
import android.widget.RadioGroup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class OmarchyThemes {
    private static final List<String> SLUGS = new ArrayList<>();
    private static final List<String> LABELS = new ArrayList<>();
    private static Map<String, ez> EXTRA_MAP;

    private static void add(Map<String, ez> m, String slug, String label, ez theme) {
        SLUGS.add(slug);
        LABELS.add(label);
        m.put(slug, theme);
    }

    private static synchronized Map<String, ez> ensureExtras() {
        if (EXTRA_MAP == null) {
            SLUGS.clear();
            LABELS.clear();
            Map<String, ez> m = new LinkedHashMap<>();
        add(m, "catppuccin_macchiato", "Catppuccin Macchiato", new ez(-3759882, -3484683, -14407878, -13223345, -11973276, -11775897, -15197914, -5842283, -1125217, -677505, -7219229, -9538675, -14802896, -7688716, -5717257, -7612982, -1210474, -7754509, -3550476, -10121325, -9798228, -10125972, -7285022));
        add(m, "catppuccin_frappe", "Catppuccin Frappé", new ez(-3498266, -3747595, -13618106, -12499623, -11446419, -11249296, -14473676, -5844599, -1718128, -1073290, -6696485, -9209452, -14078916, -7558418, -5586702, -8271682, -1604988, -7624211, -3813388, -10187375, -9535314, -9731987, -6762278));
        add(m, "tokyo_night_storm", "Tokyo Night Storm", new ez(-8805898, -4208140, -14473414, -13486260, -12893599, -11972760, -15065554, -6435479, -2118041, -90781, -9250359, -11182456, -14736587, -8740362, -6440199, -8531969, -625267, -8674826, -4142604, -10777938, -10849620, -10521000, -9184823));
        add(m, "gruvbox", "Gruvbox", new ez(-8540509, -2834792, -14145496, -12830666, -11515579, -11449277, -15329770, -5654939, -2578857, -1996964, -7752574, -8622236, -14803426, -8606302, -6306885, -7818367, -1414814, -8540766, -2900585, -10060704, -10060684, -9802422, -7752831));
        add(m, "nord", "Nord", new ez(-8281663, -2564375, -13749184, -12893614, -12366754, -11051671, -15131613, -6046068, -1324149, -2779526, -7357253, -10063744, -14538960, -8347456, -6112815, -7814960, -4234902, -8281920, -2630168, -10123369, -10324336, -9996694, -7423046));
        add(m, "kanagawa", "Kanagawa", new ez(-2304070, -2369863, -14737624, -14536119, -13224378, -11777205, -15658730, -9005974, -4152466, -4099752, -8738657, -9277079, -15263970, -2304327, -1711668, -9792119, -3981245, -2238791, -2369607, -11900820, -7764352, -12231849, -8804450));
        add(m, "kanagawa_dragon", "Kanagawa Dragon", new ez(-7625552, -3814971, -15198698, -14145753, -13027274, -12435136, -15922164, -7693701, -3886454, -4812165, -7037003, -8748158, -15592945, -7691345, -5653307, -7428958, -3902354, -7625809, -3880764, -10458005, -10326413, -11446454, -7102796));
        add(m, "everforest", "Everforest", new ez(-8406093, -2898262, -13814469, -13353148, -12761011, -11184042, -15196896, -5783424, -2376577, -2056833, -8142702, -8816530, -14604500, -8471886, -6238777, -8208495, -1671552, -8406350, -2964055, -10516881, -10583424, -10193571, -8142959));
        add(m, "rose_pine", "Rosé Pine", new ez(-1327942, -2040076, -15132892, -14277830, -12567214, -11974826, -15527652, -13536113, -605833, -1393735, -6500392, -9540986, -14738130, -3889177, -2900243, -6566185, -1347694, -3954970, -2105869, -9993583, -8228196, -13941410, -6500649));
        add(m, "rose_pine_moon", "Rosé Pine Moon", new ez(-1402217, -2040333, -14474954, -13028014, -12304038, -11514268, -15132890, -12677200, -671626, -1468010, -6435113, -9606779, -14014657, -3889434, -2966036, -6565929, -1413487, -3823898, -1974797, -9467236, -8096608, -12887175, -6500393));
        add(m, "ristretto", "Ristretto", new ez(-815760, -1648165, -13884123, -12767446, -12566975, -10923951, -15199212, -5383560, -406420, -288137, -6557215, -9279126, -14607589, -881553, -611435, -8004916, -169853, -816017, -1713958, -10121853, -6658472, -9668789, -6623008));
        add(m, "matte_black", "Matte Black", new ez(-1667571, -4276803, -15592942, -14869219, -14013910, -12895429, -16185079, -16121, -4645860, -3785411, -1381654, -11184811, -15921907, -1733364, -1266868, -4211267, -2924705, -1667828, -4342083, -9013642, -7840740, -8625644, -1447447));
        add(m, "vantablack", "Vantablack", new ez(-7500403, -65794, -16711424, -15066598, -13948117, -12763843, -16316665, -4802890, -3223858, -4605511, -5197648, -11513776, -16250872, -7566196, -5526613, -5263441, -5987164, -7500660, -258, -9671572, -10724260, -10790053, -5197905));
        add(m, "anduril_bluechip", "Anduril Bluechip", new ez(-12747777, -1052950, -16119028, -15066082, -15588019, -12500671, -16645887, -7362950, -4546688, -3110315, -9451796, -8947590, -16382201, -12813570, -9462273, -12604970, -2604721, -12748034, -2698035, -13735293, -14135130, -11839931, -9517589));
        add(m, "ethereal", "Ethereal", new ez(-8551719, -12627, -16381154, -15525318, -14340522, -12436928, -16579056, -7166573, -1459377, -1340588, -2102544, -9601610, -16513002, -8617512, -6315293, -6045743, -1221798, -8551976, -78420, -10324595, -11446120, -12037025, -2168337));
        add(m, "hackerman", "Hackerman", new ez(-8193124, -2230273, -16053226, -15394776, -14736070, -12762034, -16382452, -11540337, -11470892, -11470941, -3014658, -9802091, -16250608, -8258917, -6095690, -8587017, -11470734, -8193381, -2296066, -11627622, -11497365, -13799597, -3080451));
        add(m, "jade_horse", "Jade Horse", new ez(-7615567, -984332, -15456736, -14664911, -13938361, -11970221, -16115949, -7681360, -3814255, -2970739, -6103846, -7230049, -15786471, -7615824, -5645883, -7944251, -2585199, -7550288, -2101787, -10975102, -10776964, -11700377, -6169639));
        add(m, "last_horizon", "Last Horizon", new ez(-4876400, -1909284, -15987956, -14737889, -10989999, -12632770, -16382458, -7886416, -9740685, -7114121, -5922634, -11055792, -16185335, -4942193, -3624275, -5988427, -3961989, -4876657, -328453, -9869966, -7966096, -11839396, -5922891));
        add(m, "lumon", "Lumon", new ez(-7616021, -852737, -15326163, -14996160, -14402218, -11839393, -16051690, -10578500, -9460535, -7681814, -3019016, -11696464, -15721695, -7616278, -5646352, -4922122, -11762257, -7550742, -2694418, -9465180, -10976352, -13149836, -3084809));
        add(m, "lupine", "Lupine", new ez(-13474581, -16776959, -394759, -1776412, -3092272, -4276547, -2171170, -11915312, -16617506, -16683299, -13007105, -9145228, -1250068, -13540374, -14333266, -15964194, -3604284, -13474838, -14671840, -9592864, -8283426, -6055717, -13072898));
        add(m, "miasma", "Miasma", new ez(-8879541, -4013392, -14540254, -13882324, -13092808, -12040124, -15658735, -10516641, -5018301, -7511486, -3562156, -11250604, -15132391, -8945334, -6577542, -3627949, -9939134, -8879798, -4079185, -8229054, -10986174, -12496319, -3562413));
        add(m, "retro_82", "Retro 82", new ez(-349848, -598868, -16443346, -16112320, -15511974, -12630196, -16643049, -16612463, -1475780, -415641, -7553096, -12611702, -16575966, -350105, -278641, -7618889, -502491, -284569, -664661, -11371902, -7963551, -16298910, -7553353));
        add(m, "solitude", "Solitude", new ez(-8814202, -5919052, -15723755, -14868189, -13353663, -13354949, -16250357, -6314583, -2499620, -6380892, -9408400, -11841963, -15987184, -8879995, -6511963, -9474193, -11117216, -8814459, -3486516, -11842483, -11116700, -11249573, -9408657));
        add(m, "starship", "Starship", new ez(-24822, -131587, -14935010, -13882322, -12961220, -11382188, -15856112, -90615, -15750, -38339, -3281158, -6776675, -15329768, -25079, -18358, -5841681, -41142, -90359, -657929, -9466472, -6525917, -8037345, -3346951));
        add(m, "rose_pine_dawn", "Rosé Pine Dawn", new ez(-11103073, -11054471, -330515, -857631, -2106663, -2896431, -1975339, -14128765, -1401548, -3178409, -2653570, -6777947, -1185823, -11168866, -12554634, -2719363, -4955270, -11103330, -11120264, -1855317, -6637636, -6442054, -2653827));
        add(m, "flexoki_light", "Flexoki Light", new ez(-14655834, -15724785, -784, -1645351, -3224125, -3750982, -1711400, -7890375, -3104235, -3115221, -12932705, -7895680, -856092, -14721627, -15186309, -12998498, -3060415, -14656091, -15790578, -7879495, -8939852, -4274794, -12932962));
        add(m, "omarchy_white", "Omarchy White", new ez(-9539986, -16645888, -66051, -4144960, -2829100, -4013374, -1513240, -12961222, -11908534, -12829636, -12698050, -4210753, -723724, -9605779, -11447983, -12698307, -14079703, -9540243, -16711168, -8882056, -6184543, -7829625, -12632771));
        add(m, "one_dark", "One Dark", new ez(-3770147, -2630944, -14144460, -13486014, -12696495, -11381155, -14999769, -6765703, -1720197, -3040666, -11094334, -10722448, -14605013, -10375185, -7682829, -11160127, -2069387, -10440978, -5524801, -12157560, -11502944, -10653095, -11094591));
        add(m, "monokai_pro", "Monokai Pro", new ez(-10138, -197382, -13817298, -12632768, -10790564, -10527649, -15132646, -5645194, -75931, -223129, -8856344, -9277326, -14541022, -10395, -7538, -8922137, -40568, -75675, -263175, -10512995, -5400479, -9666473, -8856601));
        add(m, "ayu_mirage", "Ayu Mirage", new ez(-13210, -2500658, -14736336, -14143939, -13353140, -11776170, -15460059, -4528514, -10880, -22695, -6953269, -9405812, -15131094, -79003, -9842, -7019062, -882823, -13467, -3420986, -10185845, -6650279, -10126504, -6953526));
        add(m, "solarized_dark", "Solarized Dark", new ez(-13983336, -1120043, -16766154, -16304574, -15907244, -13019044, -16770784, -8021760, -4880128, -3454186, -14049129, -10126461, -16768725, -14251054, -10573346, -13983593, -2346449, -14316847, -7102047, -15044239, -15046509, -12820442, -13918057));
        add(m, "solarized_light", "Solarized Light", new ez(-14048873, -16370367, -133405, -1185836, -2172731, -4011844, -1777973, -8087552, -4945920, -3519979, -13983337, -7167840, -1120300, -14251311, -14915685, -13917801, -2412242, -14185775, -10981771, -8207949, -8211764, -4012164, -14048617));
            EXTRA_MAP = m;
        }
        return EXTRA_MAP;
    }

    public static Map<String, ez> buildFullMap() {
        LinkedHashMap<String, ez> all = new LinkedHashMap<>();
        all.put("teyin", fz.a);
        all.put("mako", fz.b);
        all.put("rama", fz.c);
        all.put("catppuccin_mocha", fz.d);
        all.put("catppuccin_latte", fz.e);
        all.put("dracula", fz.f);
        all.put("melange", fz.g);
        all.put("tokyo_night", fz.h);
        all.put("mono_dark", fz.i);
        all.put("mono_light", fz.j);
        all.putAll(ensureExtras());
        return all;
    }

    public static ez resolve(Context ctx, String slug) {
        if ("custom".equals(slug)) {
            return ctx != null ? cz.c(ctx) : fz.a;
        }
        if (slug != null) {
            Map<String, ez> k = fz.k;
            if (k != null) {
                ez found = k.get(slug);
                if (found != null) return found;
            }
            ez extra = ensureExtras().get(slug);
            if (extra != null) return extra;
        }
        return fz.a;
    }

    public static void setupSettings(
            final Activity act,
            final RadioGroup group,
            final View customView,
            final RadioGroup.OnCheckedChangeListener orig) {
        if (act == null || group == null) return;
        ensureExtras();

        RadioButton template = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child instanceof RadioButton) {
                template = (RadioButton) child;
                break;
            }
        }

        View customBtn = group.findViewById(0x7f090157);
        int insertIdx = (customBtn != null) ? group.indexOfChild(customBtn) : group.getChildCount();
        if (insertIdx < 0) insertIdx = group.getChildCount();

        SharedPreferences sp = act.getSharedPreferences("settings", 0);
        String current = sp.getString("app:theme:name", "");
        int matchId = -1;

        for (int i = 0; i < SLUGS.size(); i++) {
            String slug = SLUGS.get(i);
            String label = LABELS.get(i);
            RadioButton rb = new RadioButton(act);
            int id = View.generateViewId();
            rb.setId(id);
            rb.setTag(slug);
            rb.setText(label);

            if (template != null) {
                rb.setTypeface(template.getTypeface());
                rb.setTextSize(TypedValue.COMPLEX_UNIT_PX, template.getTextSize());
                if (template.getTextColors() != null) {
                    rb.setTextColor(template.getTextColors());
                }
                if (template.getButtonTintList() != null) {
                    rb.setButtonTintList(template.getButtonTintList());
                }
                rb.setPadding(
                    template.getPaddingLeft(),
                    template.getPaddingTop(),
                    template.getPaddingRight(),
                    template.getPaddingBottom()
                );
                rb.setMinHeight(template.getMinHeight());
                rb.setGravity(template.getGravity());
                ViewGroup.LayoutParams tlp = template.getLayoutParams();
                RadioGroup.LayoutParams lp = new RadioGroup.LayoutParams(
                    tlp != null ? tlp.width : ViewGroup.LayoutParams.MATCH_PARENT,
                    tlp != null ? tlp.height : ViewGroup.LayoutParams.WRAP_CONTENT
                );
                if (tlp instanceof ViewGroup.MarginLayoutParams) {
                    ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) tlp;
                    lp.setMargins(mlp.leftMargin, mlp.topMargin, mlp.rightMargin, mlp.bottomMargin);
                }
                rb.setLayoutParams(lp);
            }

            group.addView(rb, insertIdx++);
            if (slug.equals(current)) {
                matchId = id;
            }
        }

        if (matchId != -1) {
            group.check(matchId);
        }

        group.setOnCheckedChangeListener(new RadioGroup.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(RadioGroup g, int checkedId) {
                if (checkedId == -1) return;
                View v = g.findViewById(checkedId);
                Object tag = (v != null) ? v.getTag() : null;
                if (tag instanceof String) {
                    String slug = (String) tag;
                    if (customView != null) {
                        customView.setVisibility(View.GONE);
                    }
                    SharedPreferences prefs = act.getSharedPreferences("settings", 0);
                    String prev = prefs.getString("app:theme:name", "");
                    if (!slug.equals(prev)) {
                        prefs.edit().putString("app:theme:name", slug).apply();
                        act.recreate();
                    }
                } else if (orig != null) {
                    orig.onCheckedChanged(g, checkedId);
                }
            }
        });
    }
}
