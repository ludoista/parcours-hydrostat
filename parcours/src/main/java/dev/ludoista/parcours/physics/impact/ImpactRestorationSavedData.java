package dev.ludoista.parcours.physics.impact;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.ludoista.parcours.ParcoursMod;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.objects.ObjectIterator;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.FenceGateBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.VoxelShape;

import java.util.ArrayList;
import java.util.List;

/**
 * Crash-safe, non-destructive persistence queue for kinetic impact breaches:
 * restores shattered glass/glass panes with their exact original {@link BlockState}
 * and auto-closes impact-opened wooden doors and fence gates after their timer expires.
 */
public final class ImpactRestorationSavedData extends SavedData {
	public static final int POSTPONE_TICKS_WHEN_OCCUPIED = 20;

	public record Entry(
		BlockPos pos,
		BlockState originalState,
		int ticksRemaining,
		boolean isDoorClose
	) {
		public static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
			BlockPos.CODEC.fieldOf("pos").forGetter(Entry::pos),
			BlockState.CODEC.fieldOf("state").forGetter(Entry::originalState),
			Codec.INT.fieldOf("ticks").forGetter(Entry::ticksRemaining),
			Codec.BOOL.fieldOf("door_close").forGetter(Entry::isDoorClose)
		).apply(instance, Entry::new));
	}

	public static final Codec<ImpactRestorationSavedData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
		Entry.CODEC.listOf().fieldOf("entries").forGetter(ImpactRestorationSavedData::toEntryList)
	).apply(instance, ImpactRestorationSavedData::fromEntryList));

	/**
	 * Minecraft 26.3 {@link SavedDataType} requires a non-null {@link DataFixTypes} because
	 * {@code SavedDataStorage#readTagFromDisk} dereferences {@code dataFixType} without a null check.
	 */
	public static final SavedDataType<ImpactRestorationSavedData> TYPE = new SavedDataType<>(
		Identifier.fromNamespaceAndPath(ParcoursMod.MOD_ID, "impact_restoration"),
		ImpactRestorationSavedData::new,
		CODEC,
		DataFixTypes.SAVED_DATA_COMMAND_STORAGE
	);

	private static final class PendingEntry {
		final BlockPos pos;
		final BlockState originalState;
		int ticksRemaining;
		final boolean isDoorClose;

		PendingEntry(BlockPos pos, BlockState originalState, int ticksRemaining, boolean isDoorClose) {
			this.pos = pos.immutable();
			this.originalState = originalState;
			this.ticksRemaining = ticksRemaining;
			this.isDoorClose = isDoorClose;
		}
	}

	private final Long2ObjectOpenHashMap<PendingEntry> pending = new Long2ObjectOpenHashMap<>();

	public ImpactRestorationSavedData() {
	}

	public static ImpactRestorationSavedData get(ServerLevel level) {
		return level.getDataStorage().computeIfAbsent(TYPE);
	}

	public static ImpactRestorationSavedData fromEntryList(List<Entry> entries) {
		ImpactRestorationSavedData data = new ImpactRestorationSavedData();
		for (Entry entry : entries) {
			data.pending.put(
				entry.pos().asLong(),
				new PendingEntry(entry.pos(), entry.originalState(), entry.ticksRemaining(), entry.isDoorClose())
			);
		}
		return data;
	}

	public List<Entry> toEntryList() {
		List<Entry> list = new ArrayList<>(this.pending.size());
		for (PendingEntry entry : this.pending.values()) {
			list.add(new Entry(entry.pos, entry.originalState, entry.ticksRemaining, entry.isDoorClose));
		}
		return list;
	}

	public int size() {
		return this.pending.size();
	}

	public boolean isEmpty() {
		return this.pending.isEmpty();
	}

	/**
	 * Schedules an exact {@link BlockState} glass restoration. If the position is already queued,
	 * preserves the original state and refreshes the countdown.
	 */
	public void scheduleGlassRestore(BlockPos pos, BlockState originalState, int ticks) {
		long key = pos.asLong();
		PendingEntry existing = this.pending.get(key);
		if (existing != null && !existing.isDoorClose) {
			existing.ticksRemaining = Math.max(existing.ticksRemaining, ticks);
		} else {
			this.pending.put(key, new PendingEntry(pos, originalState, ticks, false));
		}
		setDirty();
	}

	/**
	 * Schedules automatic closing of an impact-opened wooden door or fence gate.
	 */
	public void scheduleDoorClose(BlockPos pos, BlockState doorState, int ticks) {
		long key = pos.asLong();
		PendingEntry existing = this.pending.get(key);
		if (existing != null && existing.isDoorClose) {
			existing.ticksRemaining = Math.max(existing.ticksRemaining, ticks);
		} else if (existing == null) {
			this.pending.put(key, new PendingEntry(pos, doorState, ticks, true));
		}
		setDirty();
	}

	/**
	 * Advances restoration timers once per server world tick.
	 * Uses {@code get(TYPE)} so worlds without impact breaches allocate zero SavedData.
	 */
	public static void tickWorld(ServerLevel level) {
		ImpactRestorationSavedData data = level.getDataStorage().get(TYPE);
		if (data == null || data.pending.isEmpty()) {
			return;
		}
		data.tickEntries(level);
	}

	/**
	 * Immediately restores all loaded pending blocks on graceful server shutdown
	 * as a second layer of protection alongside disk persistence.
	 */
	public static void restoreAllOnShutdown(MinecraftServer server) {
		for (ServerLevel level : server.getAllLevels()) {
			ImpactRestorationSavedData data = level.getDataStorage().get(TYPE);
			if (data == null || data.pending.isEmpty()) {
				continue;
			}
			ObjectIterator<Long2ObjectMap.Entry<PendingEntry>> it = data.pending.long2ObjectEntrySet().fastIterator();
			boolean changed = false;
			while (it.hasNext()) {
				PendingEntry entry = it.next().getValue();
				if (!level.isLoaded(entry.pos)) {
					continue;
				}
				applyRestoration(level, entry, false);
				it.remove();
				changed = true;
			}
			if (changed) {
				data.setDirty();
			}
		}
	}

	private void tickEntries(ServerLevel level) {
		ObjectIterator<Long2ObjectMap.Entry<PendingEntry>> it = this.pending.long2ObjectEntrySet().fastIterator();
		boolean changed = false;
		while (it.hasNext()) {
			PendingEntry entry = it.next().getValue();
			if (entry.ticksRemaining > 0) {
				entry.ticksRemaining--;
				changed = true;
			}
			if (entry.ticksRemaining > 0) {
				continue;
			}
			if (!level.isLoaded(entry.pos)) {
				continue;
			}
			if (isOccupiedByLivingEntity(level, entry)) {
				entry.ticksRemaining = POSTPONE_TICKS_WHEN_OCCUPIED;
				changed = true;
				continue;
			}
			applyRestoration(level, entry, true);
			it.remove();
			changed = true;
		}
		if (changed) {
			setDirty();
		}
	}

	private static boolean isOccupiedByLivingEntity(ServerLevel level, PendingEntry entry) {
		AABB targetBox = computeFutureCollisionBox(level, entry);
		List<Entity> entities = level.getEntities(
			(Entity) null,
			targetBox,
			e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator()
		);
		return !entities.isEmpty();
	}

	private static AABB computeFutureCollisionBox(ServerLevel level, PendingEntry entry) {
		BlockState futureState = entry.originalState;
		if (entry.isDoorClose) {
			BlockState current = level.getBlockState(entry.pos);
			if (current.getBlock() instanceof DoorBlock) {
				futureState = current.setValue(DoorBlock.OPEN, false);
			} else if (current.getBlock() instanceof FenceGateBlock) {
				futureState = current.setValue(FenceGateBlock.OPEN, false);
			}
		}
		VoxelShape shape = futureState.getCollisionShape(level, entry.pos);
		if (!shape.isEmpty()) {
			AABB box = shape.bounds().move(entry.pos);
			if (entry.isDoorClose && futureState.getBlock() instanceof DoorBlock) {
				// Cover both lower and upper halves of the door frame
				return box.expandTowards(0.0, 1.0, 0.0).inflate(0.05, 0.0, 0.05);
			}
			return box.inflate(0.02);
		}
		return new AABB(entry.pos);
	}

	private static void applyRestoration(ServerLevel level, PendingEntry entry, boolean playAudio) {
		BlockState current = level.getBlockState(entry.pos);
		if (entry.isDoorClose) {
			if (current.getBlock() instanceof DoorBlock door && door.isOpen(current)) {
				door.setOpen(null, level, current, entry.pos, false);
			} else if (current.getBlock() instanceof FenceGateBlock && current.getValue(FenceGateBlock.OPEN)) {
				level.setBlock(entry.pos, current.setValue(FenceGateBlock.OPEN, false), Block.UPDATE_ALL);
				if (playAudio) {
					level.playSound(null, entry.pos, SoundEvents.FENCE_GATE_CLOSE, SoundSource.BLOCKS, 0.8f, 1.0f);
				}
			}
			return;
		}

		// Non-destructive glass restoration: only restore if the space is still air/empty
		if (current.isAir()) {
			level.setBlock(entry.pos, entry.originalState, Block.UPDATE_ALL);
			if (playAudio) {
				level.playSound(null, entry.pos, SoundEvents.AMETHYST_BLOCK_CHIME, SoundSource.BLOCKS, 0.35f, 1.35f);
			}
		}
	}
}
