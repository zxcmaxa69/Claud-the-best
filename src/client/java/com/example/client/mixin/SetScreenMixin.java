package com.example.client.mixin;

import com.example.client.ExampleModClient;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * AutoTrade ishlayotganda foydalanuvchi ESC/chat/menyuda tursa, dvigatel ochgan savdo/ombor
 * oynasi ochilmaydi va foydalanuvchining oynasi yopilmaydi. Savdo menyu orqali bajariladi.
 */
@Mixin(Minecraft.class)
public class SetScreenMixin {

    @Inject(method = "setScreen", at = @At("HEAD"), cancellable = true)
    private void autotrade$holdScreen(Screen screen, CallbackInfo ci) {
        if (ExampleModClient.holdScreen(screen)) {
            ci.cancel();
        }
    }
}
