package nekiplay.meteorplus.features.modules.combat;

import meteordevelopment.meteorclient.events.render.Render3DEvent;
import meteordevelopment.meteorclient.settings.*;
import meteordevelopment.meteorclient.systems.friends.Friends;
import meteordevelopment.meteorclient.systems.modules.Categories;
import meteordevelopment.meteorclient.systems.modules.Module;
import meteordevelopment.meteorclient.systems.modules.Modules;
import meteordevelopment.meteorclient.utils.player.PlayerUtils;
import meteordevelopment.orbit.EventHandler;
import nekiplay.meteorplus.features.modules.combat.criticals.CriticalsPlus;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityType;
import net.minecraft.entity.LivingEntity;
import net.minecraft.entity.Tameable;
import net.minecraft.entity.effect.StatusEffects;
import net.minecraft.entity.passive.AnimalEntity;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.util.Hand;
import net.minecraft.world.GameMode;
import org.spongepowered.asm.mixin.Unique;

import java.util.Objects;
import java.util.Set;

import static nekiplay.meteorplus.features.modules.combat.criticals.CriticalsPlus.needCrit;

public class TriggerBot extends Module {
    public TriggerBot() {
        super(Categories.Combat, "Trigger-bot", "Attacks specified entities around you.");
    }

    private final SettingGroup sgGeneral = settings.getDefaultGroup();
    private final SettingGroup sgTiming = settings.createGroup("Timing");

    private final Setting<Set<EntityType<?>>> entities = sgGeneral.add(new EntityTypeListSetting.Builder()
        .name("entities")
        .description("Entities to attack.")
        .onlyAttackable()
        .build()
    );

    private final Setting<Boolean> babies = sgGeneral.add(new BoolSetting.Builder()
        .name("babies")
        .description("Whether or not to attack baby variants of the entity.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> pauseOnShield = sgGeneral.add(new BoolSetting.Builder()
        .name("pause-on-shield")
        .description("Pauses attacking while you are blocking with a shield to prevent anti-cheat flags.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Boolean> smartDelay = sgTiming.add(new BoolSetting.Builder()
        .name("smart-delay")
        .description("Uses the vanilla cooldown to attack entities.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> smartRandomDelay = sgTiming.add(new IntSetting.Builder()
        .name("smart-random-delay")
        .description("Extra random ticks to wait after the vanilla cooldown is ready.")
        .defaultValue(0)
        .min(0)
        .sliderMax(10)
        .visible(smartDelay::get)
        .build()
    );

    private final Setting<Integer> hitDelay = sgTiming.add(new IntSetting.Builder()
        .name("hit-delay")
        .description("How fast you hit the entity in ticks.")
        .defaultValue(0)
        .min(0)
        .sliderMax(60)
        .visible(() -> !smartDelay.get())
        .build()
    );

    private final Setting<Boolean> randomDelayEnabled = sgTiming.add(new BoolSetting.Builder()
        .name("random-delay-enabled")
        .description("Adds a random delay between hits to attempts.")
        .defaultValue(false)
        .visible(() -> !smartDelay.get())
        .build()
    );

    private final Setting<Integer> randomDelayMax = sgTiming.add(new IntSetting.Builder()
        .name("random-delay-max")
        .description("The maximum value for random delay.")
        .defaultValue(4)
        .min(0)
        .sliderMax(20)
        .visible(() -> randomDelayEnabled.get() && !smartDelay.get())
        .build()
    );

    private final Setting<Boolean> onlyCrits = sgTiming.add(new BoolSetting.Builder()
        .name("only-crits")
        .description("Attack enemy only if this attack crit after jump.")
        .defaultValue(true)
        .build()
    );

    @Unique
    private final Setting<Boolean> ignoreOnlyCritsOnLevitation = sgTiming.add(new BoolSetting.Builder()
        .name("ignore-only-crits-on-levitation")
        .defaultValue(true)
        .visible(onlyCrits::get)
        .build()
    );

    private final Setting<Boolean> targetDelayEnabled = sgTiming.add(new BoolSetting.Builder()
        .name("target-delay-enabled")
        .description("Requires your crosshair to be on the entity for a set time before swinging.")
        .defaultValue(true)
        .build()
    );

    private final Setting<Integer> targetDelayMin = sgTiming.add(new IntSetting.Builder()
        .name("target-delay-min")
        .description("Minimum ticks you must look at the entity before attacking.")
        .defaultValue(2)
        .min(0)
        .sliderMax(20)
        .visible(targetDelayEnabled::get)
        .build()
    );

    private final Setting<Integer> targetDelayMax = sgTiming.add(new IntSetting.Builder()
        .name("target-delay-max")
        .description("Maximum ticks you must look at the entity before attacking.")
        .defaultValue(5)
        .min(0)
        .sliderMax(20)
        .visible(targetDelayEnabled::get)
        .build()
    );

    private int hitDelayTimer;
    private int smartDelayTimer = -1;
    private Entity currentTarget = null;
    private int targetTicks = 0;
    private int requiredTargetTicks = 0;

    @Override
    public void onDeactivate() {
        hitDelayTimer = 0;
        smartDelayTimer = -1;
        currentTarget = null;
        targetTicks = 0;
        requiredTargetTicks = 0;
    }

    private boolean entityCheck(Entity entity) {
        if (entity.equals(mc.player) || entity.equals(mc.getCameraEntity())) return false;
        if ((entity instanceof LivingEntity && ((LivingEntity) entity).isDead()) || !entity.isAlive()) return false;
        if (!entities.get().contains(entity.getType())) return false;
        if (entity instanceof Tameable tameable
            && tameable.getOwner().getUuid() != null
            && tameable.getOwner().getUuid().equals(mc.player.getUuid())) return false;
        if (entity instanceof PlayerEntity player) {
            if (player.isCreative()) return false;
            if (!Friends.get().shouldAttack(player)) return false;
            AntiBotPlus antiBotPlus = Modules.get().get(AntiBotPlus.class);
            Teams teams = Modules.get().get(Teams.class);
            if (antiBotPlus != null && antiBotPlus.isBot(player)) {
                return false;
            }
            if (teams != null && teams.isInYourTeam(player)) {
                return false;
            }
        }

        return !(entity instanceof AnimalEntity) || babies.get() || !((AnimalEntity) entity).isBaby();
    }

    private boolean delayCheck() {
        if (onlyCrits.get() && !CriticalsPlus.allowCrit() && needCrit(mc.targetedEntity)) {
            if (ignoreOnlyCritsOnLevitation.get() && !Objects.requireNonNull(mc.player).hasStatusEffect(StatusEffects.LEVITATION)) {
                return false;
            }
            else if (!ignoreOnlyCritsOnLevitation.get()) {
                return false;
            }
        }

        if (smartDelay.get()) {
            if (mc.player.getAttackCooldownProgress(0.5f) >= 1) {
                if (smartDelayTimer == -1) {
                    smartDelayTimer = (int) Math.round(Math.random() * smartRandomDelay.get());
                }

                if (smartDelayTimer > 0) {
                    smartDelayTimer--;
                    return false;
                } else {
                    smartDelayTimer = -1;
                    return true;
                }
            } else {
                smartDelayTimer = -1;
                return false;
            }
        }

        if (hitDelayTimer > 0) {
            hitDelayTimer--;
            return false;
        } else {
            hitDelayTimer = hitDelay.get();
            if (randomDelayEnabled.get()) hitDelayTimer += Math.round(Math.random() * randomDelayMax.get());
            return true;
        }
    }

    @EventHandler
    private void onTick(Render3DEvent event) {
        if (!mc.player.isAlive() || PlayerUtils.getGameMode() == GameMode.SPECTATOR) return;

        if (pauseOnShield.get() && mc.player.isUsingItem() && mc.player.getActiveItem().getItem() instanceof net.minecraft.item.ShieldItem) {
            return;
        }

        Entity targeted = mc.targetedEntity;

        if (targeted != currentTarget) {
            currentTarget = targeted;
            targetTicks = 0;
            
            if (targetDelayEnabled.get() && targeted != null) {
                int min = targetDelayMin.get();
                int max = Math.max(min, targetDelayMax.get());
                requiredTargetTicks = min + (int)(Math.random() * ((max - min) + 1));
            } else {
                requiredTargetTicks = 0;
            }
        }

        if (currentTarget == null) return;

        if (targetTicks < requiredTargetTicks) {
            targetTicks++;
            return;
        }

        if (delayCheck() && entityCheck(currentTarget)) {
            hitEntity(currentTarget);
        }
    }

    private void hitEntity(Entity target) {
        mc.interactionManager.attackEntity(mc.player, target);
        mc.player.swingHand(Hand.MAIN_HAND);
    }
}