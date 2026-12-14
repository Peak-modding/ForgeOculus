package net.irisshaders.iris.mixin.forge;

import net.irisshaders.iris.compat.embeddium.impl.BlockContextHolder;
import net.irisshaders.iris.compat.embeddium.impl.VertexEncoderInterface;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.material.FluidState;
import org.embeddedt.embeddium.impl.render.chunk.compile.ChunkBuildBuffers;
import org.embeddedt.embeddium.impl.render.chunk.compile.pipeline.FluidRenderer;
import org.embeddedt.embeddium.impl.world.WorldSlice;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FluidRenderer.class, remap = false)
public abstract class MixinFluidRendererImpl implements VertexEncoderInterface {

	@Unique
	private BlockContextHolder iris$contextHolder;

	@Override
	public void iris$setContextHolder(BlockContextHolder contextHolder) {
		this.iris$contextHolder = contextHolder;
	}

	@Inject(method = "render", at = @At("RETURN"))
	private void iris$onRenderReturn(WorldSlice world, FluidState fluidState, BlockPos blockPos,
									 BlockPos offset, ChunkBuildBuffers buffers, CallbackInfo ci) {
		this.iris$contextHolder = null;
	}
}