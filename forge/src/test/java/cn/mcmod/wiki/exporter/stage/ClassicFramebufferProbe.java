package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.render.OffscreenRenderer;
import com.mojang.authlib.properties.PropertyMap;
import mezz.jei.api.gui.*;
import mezz.jei.api.ingredients.IIngredients;
import mezz.jei.api.recipe.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.main.GameConfiguration;
import net.minecraft.client.renderer.GlStateManager;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.settings.GameSettings;
import net.minecraft.util.Session;
import org.lwjgl.opengl.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.net.Proxy;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;

/** Optional hardware probe. No client main loop, login, server, display window or modpack required. */
public final class ClassicFramebufferProbe {
    private static void rect(int x, int y, int w, int h, int rgb) {
        GlStateManager.disableTexture2D();
        GL11.glColor4ub((byte)(rgb >> 16), (byte)(rgb >> 8), (byte)rgb, (byte)255);
        GL11.glBegin(GL11.GL_QUADS);
        GL11.glVertex2i(x,y);
        GL11.glVertex2i(x,y+h);
        GL11.glVertex2i(x+w,y+h);
        GL11.glVertex2i(x+w,y);
        GL11.glEnd();
    }

    private static IDrawable layer(int w, int h, int rgb) {
        return new IDrawable() {
            @Override public int getWidth() { return w; }
            @Override public int getHeight() { return h; }
            @Override public void draw(Minecraft mc, int x, int y) { rect(x,y,w,1,rgb); }
        };
    }

    public static void main(String[] args) throws Exception {
        File root = new File(".").getAbsoluteFile();
        Minecraft mc = new Minecraft(new GameConfiguration(
            new GameConfiguration.UserInformation(new Session("Probe", "00000000000000000000000000000000", "", "legacy"),
                new PropertyMap(), new PropertyMap(), Proxy.NO_PROXY),
            new GameConfiguration.DisplayInformation(64,64,false,false),
            new GameConfiguration.FolderInformation(root,root,root,null),
            new GameConfiguration.GameInformation(false, "1.12.2", "release"),
            new GameConfiguration.ServerInformation(null,0)));
        mc.gameSettings = new GameSettings();
        mc.gameSettings.fboEnable = true;
        Pbuffer surface = new Pbuffer(64,64,new PixelFormat().withAlphaBits(8).withDepthBits(24), null);
        try {
            surface.makeCurrent();
            OpenGlHelper.initializeTextures();
            GL11.glViewport(0,0,64,64);
            System.out.println("GL " + GL11.glGetString(GL11.GL_RENDERER));
            IRecipeCategory<IRecipeWrapper> category = new IRecipeCategory<IRecipeWrapper>() {
                public String getUid() { return "probe.machine"; }
                public String getTitle() { return "Probe"; }
                public String getModName() { return "Probe"; }
                public IDrawable getBackground() { return layer(41,29,0xff0000); }
                public void setRecipe(IRecipeLayout layout, IRecipeWrapper recipe, IIngredients ingredients) {
                    layout.getItemStacks().init(0,true,2,3);
                    layout.getItemStacks().setBackground(0,layer(18,18,0x00ff00));
                    layout.getFluidStacks().init(0,false,30,4,7,18,1000,true,layer(7,18,0x0000ff));
                }
                public void drawExtras(Minecraft client) { rect(22,11,4,4,0xffff00); }
            };
            List<Throwable> failures = new ArrayList<>();
            IRecipeWrapper wrapper = new IRecipeWrapper() {
                public void getIngredients(IIngredients values) {}
                public void drawInfo(Minecraft client,int w,int h,int x,int y) {
                    if (x != -10000 || y != -10000 || w != 41 || h != 29) throw new AssertionError();
                    rect(4,h-1,13,1,0xff00ff);
                    GlStateManager.pushMatrix();
                    throw new IllegalStateException("deliberately interrupted after drawing");
                }
            };
            JeiLayoutCapture capture = new JeiLayoutCapture(null, failures::add);
            capture.capture(category, wrapper);
            for (int i = 0; i < 3; i++) {
                BufferedImage image = OffscreenRenderer.renderJei(41,29,() -> capture.draw(mc,wrapper,category.getBackground()));
                OffscreenRenderer.write(image,Paths.get("machine.png").toAbsolutePath());
                for (int y = 0; y < 29; y++) for (int x = 0; x < 41; x++) {
                    int expected = y == 0 ? 0xffff0000 : y == 3 && x >= 2 && x < 20 ? 0xff00ff00 :
                        y == 4 && x >= 30 && x < 37 ? 0xff0000ff :
                        x >= 22 && x < 26 && y >= 11 && y < 15 ? 0xffffff00 :
                        y == 28 && x >= 4 && x < 17 ? 0xffff00ff : 0;
                    if (image.getRGB(x,y) != expected) throw new AssertionError(x + "," + y + " pixel " + Integer.toHexString(image.getRGB(x,y)));
                }
                if (GL11.glGetError() != GL11.GL_NO_ERROR || GL11.glGetInteger(GL11.GL_MODELVIEW_STACK_DEPTH) != 1 ||
                    failures.size() != i + 1 || !(failures.get(i) instanceof IllegalStateException)) throw new AssertionError(failures);
            }
            System.out.println("PASS 3 x 41x29 RGBA, all layer pixels, transparent interiors, matrix and exception recovery");
            if (args.length == 1 && "client".equals(args[0])) ClassicClientProbe.run(mc);
        } finally { surface.destroy(); }
    }
}
