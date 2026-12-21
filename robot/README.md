# Send to robot: robot side

Copy these into `TeamCode/src/main/java/org/firstinspires/ftc/teamcode/`
once, together with `RobotActions.java` from the Visualizer
(Export > Send to robot > Save RobotActions.java), then install the app.

- `PedroWeb.java` receives routines on the Robot Controller web server
  (`http://192.168.43.1:8080/pedro`) and keeps them in `FIRST/pedro/routines`.
  It also hands a saved routine back, for **Load from robot** in the Visualizer.
- `PedroRoutine.java` rebuilds the paths with the same Pedro calls the
  sequential export writes.
- `PedroRoutineRun.java` is the "기리고차 경로 실행" OpMode: pick a routine
  with D-pad up/down during Init.
- `StuckGuard.java` (required) follows each path like Pedro's `follow`, but
  a robot pinned on a wall or the HIVE backs off 6 in and drives straight to
  the path's end, at most twice, then moves on to the next step instead of
  pushing there for the rest of the auto. Exported OpModes import it too.
  It needs odometry pods (Pinpoint); tune the numbers at the top of the file.
- `AutoShooter.java` (optional) aims the webcam turret and runs the learned
  flywheel speed. To use it in every auto, put these in the Visualizer's
  hardware code (the same text works in the Java export and in RobotActions):
  - imports: `import org.firstinspires.ftc.teamcode.AutoShooter;`,
    `import static com.pedropathing.ivy.Scheduler.schedule;`,
    `import static com.pedropathing.ivy.commands.Commands.infinite;`
  - init code: `AutoShooter.autoStart("intake", "shooter", "Webcam 1", () -> alliance);`,
    `AutoShooter.usePinpoint("pinpoint1");` (keeps the turret on the CELL
    while the robot turns), `AutoShooter.feeder = on -> { /* feeder motors on/off */ };`,
    `schedule(infinite(AutoShooter::autoUpdate));`
  - actions: `AutoShooter.autoSpin(true);` while driving to the shot,
    `AutoShooter.autoFire(true);` … `AutoShooter.autoFire(false);` after it.

  Each auto's side comes from the Red/Blue toggle at the top of Robot
  actions: the Java export writes it as the `alliance` field, and Send to
  robot hands it to `RobotActions.alliance` before the routine starts. Line
  the turret up straight ahead before Init.

Needs Pedro 3, `com.pedropathing.ivy:core` and `:pedro` 1.1.1, and
`org.firstinspires.ftc.teamcode.pedro.Constants`. Reinstall only when robot
actions change; the OpMode refuses to start until RobotActions matches.
