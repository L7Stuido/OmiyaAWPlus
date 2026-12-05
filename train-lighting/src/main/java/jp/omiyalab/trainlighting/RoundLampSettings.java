package jp.omiyalab.trainlighting;

/** Wrench settings shared by the lens and projected light of round and rotating lamps. */
public interface RoundLampSettings {
    double DEFAULT_ROTOR_ANGLE = Math.toDegrees(Math.acos(0.84));

    double omiyaLightBrightness();
    double omiyaBeamAngle();
}
