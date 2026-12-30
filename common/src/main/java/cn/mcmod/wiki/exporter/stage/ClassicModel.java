package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.ObjVertexConsumer;
import net.minecraft.client.model.*;
import net.minecraft.util.math.Vec3d;
import java.util.*;
import javax.vecmath.Matrix4d;
import javax.vecmath.Point3d;
import javax.vecmath.Vector3d;

/** Traverse only roots, accumulating the same Z/Y/X rotations as ModelRenderer.render. */
final class ClassicModel {
    static ObjVertexConsumer mesh(ModelBase model) {
        ObjVertexConsumer result = new ObjVertexConsumer();
        Set<ModelRenderer> children = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ModelRenderer part : model.boxList) if (part.childModels != null) children.addAll(part.childModels);
        Matrix4d identity = new Matrix4d();
        identity.setIdentity();
        Set<ModelRenderer> seen = Collections.newSetFromMap(new IdentityHashMap<>());
        for (ModelRenderer part : model.boxList) {
            if (!children.contains(part)) visit(part, identity, result, seen);
        }
        return result;
    }

    private static void visit(ModelRenderer part, Matrix4d parent, ObjVertexConsumer result, Set<ModelRenderer> seen) {
        if (!part.showModel || part.isHidden || !seen.add(part)) return;
        Matrix4d local = new Matrix4d(parent);
        Matrix4d step = new Matrix4d();
        step.setIdentity();
        step.setTranslation(new Vector3d(part.offsetX + part.rotationPointX / 16d,
            part.offsetY + part.rotationPointY / 16d, part.offsetZ + part.rotationPointZ / 16d));
        local.mul(step);
        step.rotZ(part.rotateAngleZ); local.mul(step);
        step.rotY(part.rotateAngleY); local.mul(step);
        step.rotX(part.rotateAngleX); local.mul(step);
        for (ModelBox box : part.cubeList) {
            TexturedQuad[] faces = ClassicAccess.field(box, "quadList", "field_78254_i");
            if (faces == null) continue;
            for (TexturedQuad quad : faces) {
                if (quad == null || quad.vertexPositions.length != 4) continue;
                PositionTextureVertex[] vertices = quad.vertexPositions;
                Point3d[] points = new Point3d[4];
                for (int i = 0; i < 4; i++) {
                    Vec3d v = vertices[i].vector3D;
                    Point3d p = new Point3d(v.x / 16d, v.y / 16d, v.z / 16d);
                    local.transform(p);
                    points[i] = p;
                }
                Vector3d a = new Vector3d(), b = new Vector3d(), normal = new Vector3d();
                a.sub(points[1], points[0]);
                b.sub(points[2], points[0]);
                normal.cross(a, b);
                if (normal.lengthSquared() != 0) normal.normalize();
                if (Boolean.TRUE.equals(ClassicAccess.field(quad, "invertNormal", "field_78238_c"))) normal.negate();
                for (int i = 0; i < 4; i++) {
                    Point3d p = points[i];
                    result.vertex(p.x, p.y, p.z).uv(vertices[i].texturePositionX, vertices[i].texturePositionY)
                        .normal((float) normal.x, (float) normal.y, (float) normal.z).endVertex();
                }
            }
        }
        if (part.childModels != null) for (ModelRenderer child : part.childModels) visit(child, local, result, seen);
    }
}
