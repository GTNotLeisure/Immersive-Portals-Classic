// Adapted for Minecraft 1.7.10 from Immersive Portals Reforged. See META-INF/NOTICE.
package dev.immersiveportals.classic.core.anim;

public enum Easing {

    LINEAR {

        @Override
        public double apply(double t) {
            return t;
        }
    },
    STEP {

        @Override
        public double apply(double t) {
            return t >= 1.0 ? 1.0 : 0.0;
        }
    },
    SINE_IN {

        @Override
        public double apply(double t) {
            return 1.0 - Math.cos(t * Math.PI * 0.5);
        }
    },
    SINE_OUT {

        @Override
        public double apply(double t) {
            return Math.sin(t * Math.PI * 0.5);
        }
    },
    SINE_IN_OUT {

        @Override
        public double apply(double t) {
            return -(Math.cos(Math.PI * t) - 1.0) * 0.5;
        }
    },
    QUAD_IN_OUT {

        @Override
        public double apply(double t) {
            return t < 0.5 ? 2 * t * t : 1 - Math.pow(-2 * t + 2, 2) * 0.5;
        }
    },
    CUBIC_IN_OUT {

        @Override
        public double apply(double t) {
            return t < 0.5 ? 4 * t * t * t : 1 - Math.pow(-2 * t + 2, 3) * 0.5;
        }
    },
    CIRC_OUT {

        @Override
        public double apply(double t) {
            return Math.sqrt(1 - Math.pow(t - 1, 2));
        }
    },
    CIRC_IN_OUT {

        @Override
        public double apply(double t) {
            return t < 0.5 ? (1 - Math.sqrt(1 - Math.pow(2 * t, 2))) * 0.5
                : (Math.sqrt(1 - Math.pow(-2 * t + 2, 2)) + 1) * 0.5;
        }
    },
    BACK_OUT {

        @Override
        public double apply(double t) {
            double c1 = 1.70158;
            double c3 = c1 + 1;
            return 1 + c3 * Math.pow(t - 1, 3) + c1 * Math.pow(t - 1, 2);
        }
    },
    ELASTIC_OUT {

        @Override
        public double apply(double t) {
            if (t <= 0 || t >= 1) {
                return t <= 0 ? 0 : 1;
            }
            double c4 = (2 * Math.PI) / 3;
            return Math.pow(2, -10 * t) * Math.sin((t * 10 - 0.75) * c4) + 1;
        }
    },
    BOUNCE_OUT {

        @Override
        public double apply(double t) {
            double n1 = 7.5625, d1 = 2.75;
            if (t < 1 / d1) {
                return n1 * t * t;
            } else if (t < 2 / d1) {
                double u = t - 1.5 / d1;
                return n1 * u * u + 0.75;
            } else if (t < 2.5 / d1) {
                double u = t - 2.25 / d1;
                return n1 * u * u + 0.9375;
            }
            double u = t - 2.625 / d1;
            return n1 * u * u + 0.984375;
        }
    };

    public abstract double apply(double t);

    public double applyClamped(double t) {
        return apply(Math.max(0.0, Math.min(1.0, t)));
    }
}
