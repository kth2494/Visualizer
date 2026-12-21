package org.firstinspires.ftc.teamcode;

import com.pedropathing.api.Paths;
import com.pedropathing.follower.Follower;
import com.pedropathing.ivy.CommandBuilder;
import com.pedropathing.math.Pose;
import com.pedropathing.math.Vector2D;
import com.pedropathing.paths.Path;

import java.util.function.LongSupplier;

/**
 * Pedro's follow command, but it never waits forever against a wall.
 *
 * Pedro's own follow ends only when the follower stops being busy, so a robot
 * pinned on a wall or the HIVE pushes there for the rest of the auto. This one
 * notices the robot has stopped short of the end, backs off, drives straight
 * to the end from where it is, and after two failed tries moves on to the next
 * step. Stopping a little short of the end also counts as arriving.
 *
 * Needs odometry pods (Pinpoint): drive encoders keep counting while the
 * wheels slip, so a pinned robot would not look stopped.
 */
public final class StuckGuard {
    /** Slower than this (inch/s) while not turning counts as stopped. */
    public static double STOPPED_SPEED = 2;
    /** Turning faster than this (rad/s) counts as moving, e.g. turning in place. */
    public static double STOPPED_TURN = 0.5;
    /** Time to get going after each start before stopping counts (s). */
    public static double START_GRACE = 0.5;
    /** Stopped this long, more than END_SLACK from the end: stuck (s). */
    public static double STUCK_TIME = 0.3;
    /** Stopped within this distance of the end (inch) counts as arrived, */
    public static double END_SLACK = 3;
    /** once stopped this long (s). */
    public static double SETTLE_TIME = 1.0;
    /** How far to back off before trying again (inch). */
    public static double BACK_OFF = 6;
    /** Longest a back-off may take (s). */
    public static double BACK_OFF_TIME = 0.6;
    /** Escapes per path before giving up on it. */
    public static int TRIES = 2;
    /** The field's middle (inch), where the second back-off leans toward. */
    public static double FIELD_CENTER = 141.5 / 2;

    /** Telemetry: escapes so far in this OpMode, and what happened last. */
    public static int escapes;
    public static String last = "";

    static LongSupplier clock = System::nanoTime;

    private StuckGuard() {}

    /** Drop-in for PedroCommands.follow. */
    public static CommandBuilder follow(Follower follower, Path path) {
        Run run = new Run(follower, path);
        return new CommandBuilder()
                .setStart(run::start)
                .setExecute(run::execute)
                .setDone(() -> run.done);
    }

    private static double seconds() {
        return clock.getAsLong() / 1e9;
    }

    private static final class Run {
        final Follower follower;
        final Path path;
        Pose end, backTo;
        double since, stoppedSince;
        int tries;
        boolean backing, done;

        Run(Follower follower, Path path) {
            this.follower = follower;
            this.path = path;
        }

        void start() {
            end = path.endPose();
            tries = 0;
            done = false;
            go(path);
        }

        void go(Path p) {
            follower.follow(p);
            backing = false;
            since = seconds();
            stoppedSince = -1;
        }

        void execute() {
            if (done) return;
            double now = seconds();
            if (backing) {
                if (follower.pose().distance(backTo) < 2 || now - since > BACK_OFF_TIME) {
                    Pose here = follower.pose();
                    go(Paths.line(here, end).linear(here, end));
                }
                return;
            }
            if (!follower.isBusy()) {
                done = true;
                return;
            }
            boolean stopped = follower.velocity().linSpeed() < STOPPED_SPEED
                    && Math.abs(follower.velocity().omega) < STOPPED_TURN;
            if (now - since < START_GRACE || !stopped) {
                stoppedSince = -1;
                return;
            }
            if (stoppedSince < 0) stoppedSince = now;
            double still = now - stoppedSince;
            if (follower.pose().distance(end) <= END_SLACK) {
                if (still > SETTLE_TIME) {
                    last = "close enough to the end";
                    done = true;
                }
                return;
            }
            if (still < STUCK_TIME) return;
            if (tries >= TRIES) {
                last = "gave up on a path";
                follower.hold(follower.pose());
                done = true;
                return;
            }
            tries++;
            escapes++;
            last = "stuck, backing off (" + tries + "/" + TRIES + ")";
            backTo = backOffPose();
            // A short path drives at full power; hold() eases in and is slower.
            Pose here = follower.pose();
            follower.follow(Paths.line(here, backTo).constant(here));
            backing = true;
            since = now;
        }

        /** Back the way it came; the second time, also toward the middle of the field. */
        Pose backOffPose() {
            Pose here = follower.pose();
            Vector2D ahead = follower.closestTangent();
            if (ahead == null || ahead.magnitude() < 1e-6) ahead = end.minus(here).toVector2D();
            Vector2D away = ahead.magnitude() < 1e-6 ? Vector2D.zero() : ahead.normalized().times(-1);
            if (tries > 1) {
                Vector2D middle = Vector2D.cartesian(FIELD_CENTER - here.x(), FIELD_CENTER - here.y());
                if (middle.magnitude() > 1e-6) away = away.plus(middle.normalized());
            }
            if (away.magnitude() < 1e-6) return here;
            Vector2D step = away.normalized().times(BACK_OFF);
            return new Pose(here.x() + step.x(), here.y() + step.y(), here.heading());
        }
    }
}
