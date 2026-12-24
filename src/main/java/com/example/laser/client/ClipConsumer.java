package com.example.laser.client;

import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexFormat;
import org.joml.Vector3f;

import java.util.ArrayList;
import java.util.List;

/** Memotong setiap quad model dengan sebuah bidang. */
public class ClipConsumer implements VertexConsumer {
    private static class V {
        float x, y, z, r, g, b, a, u, v, nx, ny, nz; int ou, ov, lu, lv;
    }

    private final VertexConsumer out;
    private final Vector3f point, normal;
    private final List<V> quad = new ArrayList<>(4);
    private V cur = new V();

    private static final float CHAR = 0.07f; // lebar bekas gosong
    private final List<float[]> edges;
    private final float ember;

    private ClipConsumer(VertexConsumer out, Vector3f point, Vector3f normal,
                         List<float[]> edges, float ember) {
        this.out = out; this.point = point; this.normal = normal;
        this.edges = edges; this.ember = ember;
    }

    static VertexConsumer wrap(RenderLayer layer, VertexConsumer out, Vector3f point, Vector3f normal,
                               List<float[]> edges, float ember) {
        return layer.getDrawMode() == VertexFormat.DrawMode.QUADS
                ? new ClipConsumer(out, point, normal, edges, ember) : out;
    }

    @Override public VertexConsumer vertex(double x, double y, double z) {
        cur.x = (float) x; cur.y = (float) y; cur.z = (float) z; return this;
    }
    @Override public VertexConsumer color(int r, int g, int b, int a) {
        cur.r = r / 255f; cur.g = g / 255f; cur.b = b / 255f; cur.a = a / 255f; return this;
    }
    @Override public VertexConsumer texture(float u, float v) { cur.u = u; cur.v = v; return this; }
    @Override public VertexConsumer overlay(int u, int v) { cur.ou = u; cur.ov = v; return this; }
    @Override public VertexConsumer light(int u, int v) { cur.lu = u; cur.lv = v; return this; }
    @Override public VertexConsumer normal(float x, float y, float z) {
        cur.nx = x; cur.ny = y; cur.nz = z; return this;
    }
    @Override public void fixedColor(int r, int g, int b, int a) {}
    @Override public void unfixColor() {}

    @Override public void next() {
        quad.add(cur);
        cur = new V();
        if (quad.size() == 4) { clip(); quad.clear(); }
    }

    private float dist(V v) {
        return (v.x - point.x) * normal.x + (v.y - point.y) * normal.y + (v.z - point.z) * normal.z;
    }

    private void clip() {
        List<V> cutPoints = new ArrayList<>(2);
        List<V> half = slicePoly(quad, 0, true, cutPoints);
        draw(slicePoly(half, CHAR, true, null), 1f);      // bagian normal
        draw(slicePoly(half, CHAR, false, null), 0.12f);  // pinggiran gosong
        if (cutPoints.size() == 2) {
            V a = cutPoints.get(0), b = cutPoints.get(1);
            edges.add(new float[]{a.x, a.y, a.z, b.x, b.y, b.z, ember});
        }
    }

    private List<V> slicePoly(List<V> in, float offset, boolean keepAbove, List<V> cutPoints) {
        List<V> poly = new ArrayList<>(8);
        float side = keepAbove ? 1 : -1;
        for (int i = 0; i < in.size(); i++) {
            V a = in.get(i), b = in.get((i + 1) % in.size());
            float da = (dist(a) - offset) * side, db = (dist(b) - offset) * side;
            if (da >= 0) poly.add(a);
            if (da >= 0 != db >= 0) {
                V v = lerp(a, b, da / (da - db));
                poly.add(v);
                if (cutPoints != null) cutPoints.add(v);
            }
        }
        return poly;
    }

    private void draw(List<V> poly, float shade) {
        for (int i = 1; i + 1 < poly.size(); i += 2) {
            emit(poly.get(0), shade); emit(poly.get(i), shade); emit(poly.get(i + 1), shade);
            emit(poly.get(Math.min(i + 2, poly.size() - 1)), shade);
        }
    }

    private static float mix(float a, float b, float t) { return a + (b - a) * t; }

    private static V lerp(V a, V b, float t) {
        V v = new V();
        v.x = mix(a.x, b.x, t); v.y = mix(a.y, b.y, t); v.z = mix(a.z, b.z, t);
        v.u = mix(a.u, b.u, t); v.v = mix(a.v, b.v, t);
        v.r = a.r; v.g = a.g; v.b = a.b; v.a = a.a;
        v.nx = a.nx; v.ny = a.ny; v.nz = a.nz;
        v.ou = a.ou; v.ov = a.ov; v.lu = a.lu; v.lv = a.lv;
        return v;
    }

    private void emit(V v, float shade) {
        out.vertex(v.x, v.y, v.z).color(v.r * shade, v.g * shade, v.b * shade, v.a).texture(v.u, v.v)
           .overlay(v.ou, v.ov).light(v.lu, v.lv).normal(v.nx, v.ny, v.nz).next();
    }
}
