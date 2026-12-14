package net.irisshaders.iris.compat.embeddium.mixin;

import net.irisshaders.iris.compat.embeddium.impl.oculus.vertices.EntityToTerrainVertexSerializer;
import net.irisshaders.iris.compat.embeddium.impl.oculus.vertices.GlyphExtVertexSerializer;
import net.irisshaders.iris.compat.embeddium.impl.oculus.vertices.IrisEntityToTerrainVertexSerializer;
import net.irisshaders.iris.compat.embeddium.impl.oculus.vertices.ModelToEntityVertexSerializer;
import org.embeddedt.embeddium.api.vertex.format.VertexFormatDescription;
import org.embeddedt.embeddium.api.vertex.serializer.VertexSerializer;
import org.embeddedt.embeddium.impl.render.vertex.serializers.VertexSerializerRegistryImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = VertexSerializerRegistryImpl.class, remap = false)
public abstract class MixinVertexSerializerRegistry {

    @Unique
    private static final VertexSerializer IRIS_ENTITY_TO_TERRAIN =
            new EntityToTerrainVertexSerializer();

    @Unique
    private static final VertexSerializer IRIS_CUSTOM_ENTITY_TO_TERRAIN =
            new IrisEntityToTerrainVertexSerializer();

    @Unique
    private static final VertexSerializer IRIS_GLYPH =
            new GlyphExtVertexSerializer();

    @Unique
    private static final VertexSerializer IRIS_MODEL_TO_ENTITY =
            new ModelToEntityVertexSerializer();

    @Inject(method = "get", at = @At("HEAD"), cancellable = true, remap = false)
    private void iris$overrideSerializer(
            VertexFormatDescription src,
            VertexFormatDescription dst,
            CallbackInfoReturnable<VertexSerializer> cir
    ) {
        /*
         * Format matching goes here once the Beddium descriptions
         * are mapped to Iris's Minecraft VertexFormats.
         */
    }
}