package dev.laffey.snowy;

import com.mojang.serialization.Codec;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

/**
 * Persistent, dimension-independent snow age. The value is measured in snow
 * layers per column (8 layers = one powder snow block).
 */
public final class SnowySnowAge extends SavedData {
	public static final SavedDataType<SnowySnowAge> TYPE = new SavedDataType<>(
		Snowy.id("snow_age"),
		SnowySnowAge::new,
		Codec.DOUBLE.xmap(SnowySnowAge::new, SnowySnowAge::getAge),
		DataFixTypes.LEVEL
	);

	/**
	 * Negative means "not initialized yet". New data is initialized from the
	 * old game-time based formula so worlds created with 0.2.0 keep a similar
	 * snow depth when they are upgraded.
	 */
	private double age = -1.0D;

	public SnowySnowAge() {
	}

	public SnowySnowAge(double age) {
		this.age = age;
	}

	public double getAge() {
		return age;
	}

	public void setAge(double age) {
		if (!Double.isFinite(age) || age < 0.0D) {
			age = 0.0D;
		}
		if (this.age != age) {
			this.age = age;
			setDirty();
		}
	}
}
