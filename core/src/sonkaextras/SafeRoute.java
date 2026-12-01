package sonkaextras;

import arc.math.geom.Intersector;

/**
 * Безопасный маршрут между опасными кругами (зонами поражения турелей): граф видимости. Чистая геометрия без движка,
 * чтобы проверяться обычным тестом.
 * <p>
 * Узлы - точки на окружностях зон (чуть снаружи), не попавшие ни в одну другую зону; рёбра - отрезки, не заходящие ни в
 * один круг. Маршрут ищет A*, затем «натягивается» (лишние промежуточные точки выкидываются, где видно напрямую).
 * Зоны в объединении (турели рядом) обходятся по внешней границе объединения: точки, оказавшиеся внутри соседней
 * зоны, узлами не становятся.
 * <p>
 * Старт и цель обязаны быть вне всех кругов: цель внутри зоны - безопасного места нет ({@code null}); старт внутри
 * вызывающий сначала выводит наружу сам (он знает, что за юнит).
 */
public final class SafeRoute{
    /** Проверка пригодности точки (проходимость для наземных); null - годятся все. */
    public interface Filter{
        boolean ok(float x, float y);
    }

    /** Допуск при сравнении с радиусом (px). */
    private static final float EPS = 0.5f;
    /**
     * Шаг узлов по окружности (px) и пределы числа узлов на одну окружность / всего. Узлы редкие нарочно: путь вдоль
     * окружности (старт у самой границы зоны, огибание «изнутри») идёт по описанному многоугольнику, и чем он грубее,
     * тем меньше промежуточных точек в приказе (лишние 2-4 px запаса на радиус несущественны).
     */
    private static final float STEP = 64f;
    private static final int MIN_PER_CIRCLE = 8, MAX_PER_CIRCLE = 24, MAX_NODES = 700;
    /** Предел проверок «отрезок против кругов» на один поиск: защита от подвисания на огромной базе. */
    private static final long MAX_TESTS = 4_000_000L;

    private final float[] zx, zy, zr;
    private final int zn;
    private long tests;

    private SafeRoute(float[] zx, float[] zy, float[] zr, int zn){
        this.zx = zx;
        this.zy = zy;
        this.zr = zr;
        this.zn = zn;
    }

    /**
     * @param zx,zy,zr круги (центр и радиус УЖЕ с запасом под юнита), первые zn штук
     * @param maxWaypoints сколько промежуточных точек допустимо (цель в счёт не идёт)
     * @return промежуточные точки парами x,y (без старта и цели; пустой массив - напрямую), либо null: цель внутри зоны,
     *         старт внутри зоны, пути нет или он слишком сложный
     */
    public static float[] find(float[] zx, float[] zy, float[] zr, int zn, float sx, float sy, float gx, float gy, int maxWaypoints, Filter filter){
        SafeRoute r = new SafeRoute(zx, zy, zr, zn);
        if(r.inside(sx, sy) || r.inside(gx, gy)) return null;
        if(r.visible(sx, sy, gx, gy)) return new float[0];
        return r.search(sx, sy, gx, gy, maxWaypoints, filter);
    }

    /** Точка строго внутри какого-либо круга. */
    private boolean inside(float x, float y){
        for(int i = 0; i < zn; i++){
            float r = zr[i] - EPS;
            float dx = x - zx[i], dy = y - zy[i];
            if(dx * dx + dy * dy < r * r) return true;
        }
        return false;
    }

    /** Отрезок не заходит ни в один круг. */
    private boolean visible(float ax, float ay, float bx, float by){
        for(int i = 0; i < zn; i++){
            tests++;
            if(Intersector.distanceSegmentPoint(ax, ay, bx, by, zx[i], zy[i]) < zr[i] - EPS) return false;
        }
        return true;
    }

    private float[] search(float sx, float sy, float gx, float gy, int maxWaypoints, Filter filter){
        //сколько узлов на каждую окружность; при переборе сжимаем пропорционально
        int[] per = new int[zn];
        int total = 0;
        for(int i = 0; i < zn; i++){
            per[i] = Math.max(MIN_PER_CIRCLE, Math.min(MAX_PER_CIRCLE, (int)Math.ceil(2 * Math.PI * zr[i] / STEP)));
            total += per[i];
        }
        if(total > MAX_NODES){
            float k = MAX_NODES / (float)total;
            total = 0;
            for(int i = 0; i < zn; i++){
                per[i] = Math.max(6, (int)(per[i] * k));
                total += per[i];
            }
        }

        float[] nx = new float[total + 2], ny = new float[total + 2];
        nx[0] = sx;
        ny[0] = sy;
        nx[1] = gx;
        ny[1] = gy;
        int n = 2;
        for(int i = 0; i < zn; i++){
            int k = per[i];
            //хорда между соседними узлами не должна резать свой круг: радиус узлов чуть больше радиуса зоны
            float rn = zr[i] / (float)Math.cos(Math.PI / k) * 1.002f + 0.25f;
            for(int j = 0; j < k; j++){
                double a = 2 * Math.PI * j / k;
                float x = zx[i] + (float)Math.cos(a) * rn, y = zy[i] + (float)Math.sin(a) * rn;
                if(inside(x, y) || (filter != null && !filter.ok(x, y))) continue;
                nx[n] = x;
                ny[n] = y;
                n++;
            }
        }

        //A*: открытое множество перебираем линейно (узлов не больше MAX_NODES + 2)
        float[] g = new float[n], f = new float[n];
        int[] parent = new int[n];
        boolean[] open = new boolean[n], closed = new boolean[n];
        java.util.Arrays.fill(g, Float.MAX_VALUE);
        java.util.Arrays.fill(parent, -1);
        g[0] = 0f;
        f[0] = dist(nx, ny, 0, 1);
        open[0] = true;

        while(true){
            int cur = -1;
            float best = Float.MAX_VALUE;
            for(int i = 0; i < n; i++){
                if(open[i] && f[i] < best){
                    best = f[i];
                    cur = i;
                }
            }
            if(cur < 0 || tests > MAX_TESTS) return null;
            if(cur == 1) break;
            open[cur] = false;
            closed[cur] = true;

            for(int v = 1; v < n; v++){
                if(closed[v] || v == cur) continue;
                float ng = g[cur] + dist(nx, ny, cur, v);
                if(ng >= g[v]) continue; //лучшего пути не даёт - видимость можно не проверять
                if(!visible(nx[cur], ny[cur], nx[v], ny[v])) continue;
                g[v] = ng;
                parent[v] = cur;
                f[v] = ng + dist(nx, ny, v, 1);
                open[v] = true;
            }
        }

        //путь от цели к старту
        int len = 1;
        for(int i = 1; i != 0; i = parent[i]) len++;
        int[] path = new int[len];
        int idx = len - 1;
        for(int i = 1; ; i = parent[i]){
            path[idx--] = i;
            if(i == 0) break;
        }

        //натягиваем: от текущей опорной точки уходим на самую дальнюю видимую
        float[] out = new float[len * 2];
        int cnt = 0, anchor = 0;
        while(anchor < len - 1){
            int far = anchor + 1;
            for(int j = len - 1; j > anchor + 1; j--){
                if(visible(nx[path[anchor]], ny[path[anchor]], nx[path[j]], ny[path[j]])){
                    far = j;
                    break;
                }
            }
            if(far == len - 1) break; //дальше видна цель
            out[cnt * 2] = nx[path[far]];
            out[cnt * 2 + 1] = ny[path[far]];
            cnt++;
            anchor = far;
        }
        if(cnt > maxWaypoints) return null;
        return java.util.Arrays.copyOf(out, cnt * 2);
    }

    private static float dist(float[] x, float[] y, int a, int b){
        float dx = x[a] - x[b], dy = y[a] - y[b];
        return (float)Math.sqrt(dx * dx + dy * dy);
    }
}
