package net.irisshaders.iris.mixin;

import com.mojang.blaze3d.shaders.Program;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(Program.class)
public interface ProgramAccessor {

    @Invoker("getId")
    int iris$invokeGetId();
}