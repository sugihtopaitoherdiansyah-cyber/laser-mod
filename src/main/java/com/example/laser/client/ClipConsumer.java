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

    private ClipConsumer(VertexConsumer out, Vector3f point, Vector3f normal) {
        this.out = out; this.point = point; this.normal = normal;
    }

    static VertexConsumer wrap(RenderLayer layer, VertexConsumer out, Vector3f point, Vector3f normal) {
        return layer.getDrawMode() == VertexFormat.DrawMode.QUADS
                ? new ClipConsumer(out, point, normal) : out;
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
        List<V> poly = new ArrayList<>(6);
        for (int i = 0; i < 4; i++) {
            V a = quad.get(i), b = quad.get((i + 1) % 4);
            float da = dist(a), db = dist(b);
            if (da >= 0) poly.add(a);
            if (da >= 0 != db >= 0) poly.add(lerp(a, b, da / (da - db)));
        }
        for (int i = 1; i + 1 < poly.size(); i += 2) {
            emit(poly.get(0)); emit(poly.get(i)); emit(poly.get(i + 1));
            emit(poly.get(Math.min(i + 2, poly.size() - 1)));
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

    private void emit(V v) {
        out.vertex(v.x, v.y, v.z).color(v.r, v.g, v.b, v.a).texture(v.u, v.v)
           .overlay(v.ou, v.ov).light(v.lu, v.lv).normal(v.nx, v.ny, v.nz).next();
    }
}
