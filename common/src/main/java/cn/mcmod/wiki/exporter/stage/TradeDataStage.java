package cn.mcmod.wiki.exporter.stage;

import cn.mcmod.wiki.exporter.task.*;
import com.google.gson.*;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraft.village.MerchantRecipe;
import net.minecraft.village.MerchantRecipeList;
import net.minecraftforge.fml.common.registry.ForgeRegistries;
import net.minecraftforge.fml.common.registry.VillagerRegistry.*;
import java.util.*;

public final class TradeDataStage extends OnceStage {
    public static final String ID = "villager_trades";
    @Override public String id() { return ID; }

    @Override protected void run(ExportContext context) throws Exception {
        JsonArray professions = new JsonArray();
        for (ResourceLocation id : new TreeSet<>(ForgeRegistries.VILLAGER_PROFESSIONS.getKeys())) {
            try {
                VillagerProfession profession = ForgeRegistries.VILLAGER_PROFESSIONS.getValue(id);
                List<VillagerCareer> careers = ClassicAccess.field(profession, "careers");
                if (careers == null) continue;
                EntityVillager villager = new EntityVillager(context.minecraft().world);
                villager.setProfession(profession);
                JsonArray levels = new JsonArray();
                for (VillagerCareer career : careers) {
                    for (int i = 0; career.getTrades(i) != null; i++) {
                        JsonArray offers = sample(context, id, i + 1, career.getTrades(i), villager);
                        if (offers.size() == 0) continue;
                        JsonObject level = new JsonObject();
                        level.addProperty("career", career.getName());
                        level.addProperty("level", i + 1);
                        level.addProperty("offer_count", offers.size());
                        level.add("offers", offers);
                        levels.add(level);
                    }
                }
                if (levels.size() == 0 && !context.matches(id)) continue;
                JsonObject row = ContentAssociationStage.base(id);
                row.addProperty("selected_namespace", context.matches(id));
                row.add("names", context.names("entity.Villager." + id.getPath()));
                row.addProperty("level_count", levels.size());
                row.add("levels", levels);
                professions.add(row);
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        JsonObject root = new JsonObject();
        root.addProperty("schema_version", "mcmods-villager-trades/v1");
        root.addProperty("source", "runtime_item_listing_sample");
        root.addProperty("complete", false);
        root.addProperty("sampling_note", "One seeded roll per Forge career, level and trade factory.");
        root.addProperty("profession_count", professions.size());
        root.add("professions", professions);
        context.writeJson("registries/villager_trades.json", root);
        context.report().addCount(ID, "villager_professions", professions.size());
    }

    static JsonArray sample(ExportContext context, ResourceLocation id, int level,
                            List<EntityVillager.ITradeList> factories, EntityVillager villager) {
        JsonArray offers = new JsonArray();
        for (int i = 0; i < factories.size(); i++) {
            try {
                MerchantRecipeList list = new MerchantRecipeList();
                factories.get(i).addMerchantRecipe(villager, list, new Random(31L * id.toString().hashCode() + 17L * level + i));
                for (MerchantRecipe recipe : list) {
                    if (!context.matches(id) && !target(context, recipe.getItemToBuy()) &&
                        !target(context, recipe.getSecondItemToBuy()) && !target(context, recipe.getItemToSell())) continue;
                    JsonObject offer = new JsonObject();
                    offer.addProperty("listing_index", i);
                    offer.add("base_cost_a", context.stackJson(recipe.getItemToBuy()));
                    offer.add("cost_a", context.stackJson(recipe.getItemToBuy()));
                    offer.add("cost_b", context.stackJson(recipe.getSecondItemToBuy()));
                    offer.add("result", context.stackJson(recipe.getItemToSell()));
                    offer.addProperty("uses", recipe.getToolUses());
                    offer.addProperty("max_uses", recipe.getMaxTradeUses());
                    offer.addProperty("reward_experience", recipe.getRewardsExp());
                    offers.add(offer);
                }
            } catch (Throwable failure) { context.report().error(ID, id, failure); }
        }
        return offers;
    }

    private static boolean target(ExportContext context, ItemStack stack) {
        return !stack.isEmpty() && context.matches(stack.getItem().getRegistryName());
    }
}
