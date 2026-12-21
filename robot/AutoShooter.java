package org.firstinspires.ftc.teamcode;

import android.util.Size;

import com.qualcomm.hardware.gobilda.GoBildaPinpointDriver;
import com.qualcomm.robotcore.eventloop.opmode.LinearOpMode;
import com.qualcomm.robotcore.eventloop.opmode.OpModeManagerImpl;
import com.qualcomm.robotcore.hardware.DcMotor;
import com.qualcomm.robotcore.hardware.DcMotorEx;
import com.qualcomm.robotcore.hardware.VoltageSensor;
import com.qualcomm.robotcore.util.Range;
import com.qualcomm.robotcore.util.ReadWriteFile;

import org.firstinspires.ftc.robotcore.external.BlocksOpModeCompanion;
import org.firstinspires.ftc.robotcore.external.ExportToBlocks;
import org.firstinspires.ftc.robotcore.external.hardware.camera.WebcamName;
import org.firstinspires.ftc.robotcore.external.navigation.AngleUnit;
import org.firstinspires.ftc.robotcore.internal.system.AppUtil;
import org.firstinspires.ftc.vision.VisionPortal;
import org.firstinspires.ftc.vision.apriltag.AprilTagClusterDetection;
import org.firstinspires.ftc.vision.apriltag.AprilTagDetection;
import org.firstinspires.ftc.vision.apriltag.AprilTagGameDatabase;
import org.firstinspires.ftc.vision.apriltag.AprilTagLibrary;
import org.firstinspires.ftc.vision.apriltag.AprilTagProcessor;
import org.firstinspires.ftc.vision.apriltag.AprilTagSingleDetection;

import java.io.File;
import java.util.Arrays;
import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 블록 에디터의 "Java Classes" 아래에 AutoShooter 블록으로 나타남. */
public class AutoShooter extends BlocksOpModeCompanion {
    // ===== 로봇에 맞게 수정 =====
    static final double TURRET_TICKS_PER_DEG = 537.7 * 5.0 / 360.0; // 모터 CPR × 기어비 / 360
    static final double TURRET_MIN_DEG = -170, TURRET_MAX_DEG = 170; // 케이블 보호
    static final double AIM_TOL_DEG = 3;                             // 터렛이 목표 각도 이만큼 안에 있어야 피드
    static final int TURRET_SIGN = 1;                                // 터렛이 CELL 반대쪽으로 돌면 -1
    static final double TURRET_POWER = 0.6;
    static final double SHOOTER_TICKS_PER_REV = 28;                  // 플라이휠 모터 엔코더 CPR
    static final double CAMERA_PITCH_DEG = 30;                       // 카메라가 위로 기울어진 각도 (CELL 밑면 태그를 올려다봄)
    static double kS = 0.05, kV = 0.00045, kP = 0.002;               // calibrate 블록으로 측정해서 교체
    static final double READY_TOL = 0.03;                            // 목표 RPM ±3% 이내면 발사 허용
    static final double BURST_TOL = 0.08;                            // 연사 중엔 ±8%까지 계속 피드
    static final double FEED_BOOST = 0.1;                            // 피드 중 공이 빼앗는 속도만큼 추가 출력
    static final double STEP_START = 60;                             // 처음 피드백 한 번당 RPM 보정량
    static final double STEP_MIN = 10;                               // 많이 쏜 칸도 최소 이만큼은 움직임
    static final double HALF_SHOTS = 10;                             // 한 칸에서 이만큼 쏘면 보정량이 절반
    static final double FALLBACK_DIST = 48;                          // 태그를 한 번도 못 봤을 때 이 거리의 RPM으로 쏨 (inch)
    static final double[] DIST = {24, 36, 48, 60, 72};               // inch
    static final double[] DEFAULT_RPM = {2600, 2900, 3200, 3500, 3800};

    static double[] rpm, shots; // shots: 칸별 쏜 횟수 (거리 비율로 나눠 셈)
    static DcMotorEx turret, shooter;
    static VoltageSensor battery;
    static AprilTagProcessor tags;
    static VisionPortal portal;
    static int firstId; // 우리 동맹 CELL 태그의 첫 ID (red 30, blue 38)
    // SDK 12 BIOBUZZ 라이브러리: CELL마다 태그 4개가 클러스터 하나로 정의돼 있고, 검출도 클러스터 단위로 나옴
    static final AprilTagLibrary LIB = AprilTagGameDatabase.getBioBuzzTagLibrary();
    static double lastRange, targetRpm, lastShotDist;
    static boolean prevShort, prevLong, feeding;
    static double[] undoRpm;   // 마지막 피드백 직전의 표 (한 번만 되돌림)
    static String status = ""; // 텔레메트리 한 줄: 지금 왜 안 쏘는지
    static GoBildaPinpointDriver pinpoint; // 로봇 heading (없으면 0으로 봄)
    static double fieldTarget; // CELL 방향 = 터렛 각도 + 로봇 heading 기준 (NaN: 아직 모름)
    enum Mode { AIM, STOPPED, HOME }
    static Mode mode;
    // 최근 터렛 각도/heading 기록: 카메라 프레임을 찍은 순간의 값으로 계산하려고 (프레임은 수십 ms 늦게 옴)
    static final int HISTORY = 32;
    static final long[] histNs = new long[HISTORY];
    static final double[] histTurret = new double[HISTORY], histHeading = new double[HISTORY];
    static int histNext;

    /** Java OpMode에서 쓸 때 init 전에 호출: AutoShooter.attach(this). 블록 OpMode에선 필요 없음 */
    public static void attach(LinearOpMode op) {
        opMode = op;
        linearOpMode = op;
        hardwareMap = op.hardwareMap;
        telemetry = op.telemetry;
    }

    @ExportToBlocks(heading = "AutoShooter 초기화", comment = "init 단계에서 한 번 호출",
            parameterLabels = {"터렛 모터 이름", "슈터 모터 이름", "웹캠 이름", "동맹 (red/blue)",
                    "터렛 영점 잡기 (오토 true / TeleOp false)"})
    public static void init(String turretName, String shooterName, String webcamName, String alliance,
                            boolean zeroTurret) {
        // static 값은 OpMode 사이에 남으므로 여기서 매번 초기화
        setAlliance(alliance);
        lastRange = -1; targetRpm = 0; lastShotDist = -1; prevShort = prevLong = feeding = false;
        countShots = true;
        autoSpin = autoFire = autoFeeding = false;
        undoRpm = null; status = ""; pinpoint = null; fieldTarget = Double.NaN; mode = Mode.AIM;
        Arrays.fill(histNs, 0); histNext = 0;

        turret = hardwareMap.get(DcMotorEx.class, turretName);
        // 엔코더 값은 OpMode가 바뀌어도 남음(허브 전원이 꺼지기 전까지): 오토에서만 지금 위치를 정면(0°)으로
        if (zeroTurret) turret.setMode(DcMotor.RunMode.STOP_AND_RESET_ENCODER);
        turret.setTargetPosition(zeroTurret ? 0 : turret.getCurrentPosition()); // init 중엔 움직이지 않음
        turret.setMode(DcMotor.RunMode.RUN_TO_POSITION);
        turret.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.BRAKE);
        turret.setPower(TURRET_POWER);

        shooter = null;
        if (shooterName != null) { // null: 테스트용 초기화 (슈터 없이)
            shooter = hardwareMap.get(DcMotorEx.class, shooterName);
            shooter.setMode(DcMotor.RunMode.RUN_WITHOUT_ENCODER);
            shooter.setZeroPowerBehavior(DcMotor.ZeroPowerBehavior.FLOAT);
            battery = hardwareMap.voltageSensor.iterator().next();
        }

        tags = new AprilTagProcessor.Builder().setTagLibrary(LIB).build();
        portal = new VisionPortal.Builder()
                .setCamera(hardwareMap.get(WebcamName.class, webcamName))
                .setCameraResolution(new Size(640, 480))
                .addProcessor(tags)
                .build();

        load();
    }

    // ===== 테스트용 블록: 슈터 없이 카메라와 터렛만 확인 =====
    @ExportToBlocks(heading = "테스트용 초기화 (터렛+카메라만)", comment = "init에서 한 번. 지금 터렛 위치를 정면(0°)으로 잡음. 슈터 블록은 쓰지 말 것",
            parameterLabels = {"터렛 모터 이름", "웹캠 이름", "동맹 (red/blue)"})
    public static void testInit(String turretName, String webcamName, String alliance) {
        init(turretName, null, webcamName, alliance, true);
        stopAim(); // 테스트는 터렛을 멈춘 상태로 시작
    }

    @ExportToBlocks(heading = "카메라 테스트 표시", comment = "매 루프 호출. 카메라 상태와 보이는 태그를 텔레메트리에 추가 (telemetry.update는 블록에서)")
    public static void cameraTest() {
        telemetry.addData("camera", "%s  %.0f fps", portal.getCameraState(), portal.getFps());
        List<AprilTagDetection> all = tags.getDetections(); // 최신 프레임 (조준용 새 프레임은 건드리지 않음)
        telemetry.addData("보이는 태그", all.size());
        String cell0 = LIB.lookupCluster(firstId).name, cell1 = LIB.lookupCluster(firstId + 4).name;
        for (AprilTagDetection d : all) {
            String name;
            boolean ours = false;
            if (d instanceof AprilTagClusterDetection) {
                AprilTagClusterDetection c = (AprilTagClusterDetection) d;
                name = c.metadata.name + " " + c.percentClusterFound + "%";
                ours = c.metadata.name.equals(cell0) || c.metadata.name.equals(cell1);
            } else if (d instanceof AprilTagSingleDetection) {
                name = "태그 " + ((AprilTagSingleDetection) d).id;
            } else {
                name = "?";
            }
            if (d.ftcPose == null) { telemetry.addLine(name + "  (거리 계산 불가)"); continue; }
            double[] rb = rangeBearing(d);
            telemetry.addLine(String.format("%s%s  거리 %.1f in  방향 %+.1f°  (x %.1f y %.1f z %.1f)",
                    ours ? "★ " : "", name, rb[0], rb[1], d.ftcPose.x, d.ftcPose.y, d.ftcPose.z));
        }
        telemetry.addLine("★ = 우리 동맹 CELL (" + allianceName().toUpperCase() + "), 방향 + = 왼쪽");
    }

    @ExportToBlocks(heading = "카메라 따라 터렛 돌리기 테스트", comment = "매 루프 호출. 켜면 CELL을 따라 터렛이 돌고, 끄면 그 자리에 멈춤",
            parameterLabels = {"켜기"})
    public static void turretFollowTest(boolean on) {
        if (on) resumeAim(); else stopAim();
        aim();
        telemetry.addData("turret", "%s  지금 %.1f°  목표 %.1f°", on ? "따라가는 중" : "멈춤",
                turret.getCurrentPosition() / TURRET_TICKS_PER_DEG, turret.getTargetPosition() / TURRET_TICKS_PER_DEG);
        telemetry.addData("CELL", lastRange > 0 ? String.format("%.1f in", lastRange)
                : Double.isNaN(fieldTarget) ? "아직 못 봄" : "안 보임 (마지막 방향 유지)");
    }

    /** 매뉴얼 9.9: red CELL 30~33, 34~37 / blue CELL 38~41, 42~45 */
    public static void setAlliance(String alliance) {
        String a = alliance.trim().toLowerCase();
        if (a.equals("red")) firstId = 30;
        else if (a.equals("blue")) firstId = 38;
        else throw new IllegalArgumentException("동맹은 red 또는 blue: " + alliance);
    }

    @ExportToBlocks(heading = "Pinpoint로 로봇 방향 읽기", comment = "init에서 AutoShooter 초기화 다음에 한 번. 로봇이 돌아도 터렛이 CELL 쪽을 유지",
            parameterLabels = {"Pinpoint 이름"})
    public static void usePinpoint(String name) {
        pinpoint = hardwareMap.get(GoBildaPinpointDriver.class, name);
    }

    @ExportToBlocks(heading = "터렛 자동조준 긴급정지", comment = "터렛 모터를 끄고 그 자리에 브레이크. 피더는 RPM만 맞으면 계속 허용")
    public static void stopAim() {
        if (mode == Mode.STOPPED) return;
        mode = Mode.STOPPED;
        turret.setPower(0);
        fieldTarget = Double.NaN;
    }

    @ExportToBlocks(heading = "터렛 위치 초기화", comment = "자동조준을 멈추고 터렛을 영점(정면 0°)으로 돌림. 다시 켜기 전까지 유지")
    public static void homeTurret() {
        if (mode == Mode.HOME) return;
        mode = Mode.HOME;
        turret.setTargetPosition(0);
        turret.setPower(TURRET_POWER);
        fieldTarget = Double.NaN;
    }

    @ExportToBlocks(heading = "터렛 자동조준 다시 켜기", comment = "긴급정지/위치 초기화 뒤 자동조준으로 돌아감 (지금 자리에서 시작)")
    public static void resumeAim() {
        if (mode == Mode.AIM) return;
        mode = Mode.AIM;
        turret.setTargetPosition(turret.getCurrentPosition());
        turret.setPower(TURRET_POWER);
    }

    // ===== Pedro 오토 연결 (Visualizer 하드웨어 초기화 코드, 모든 오토 공통):
    //   AutoShooter.autoStart("turret", "shooter", "Webcam 1", () -> alliance);
    //   AutoShooter.usePinpoint("pinpoint1");
    //   AutoShooter.feeder = on -> { ... };
    //   schedule(infinite(AutoShooter::autoUpdate));
    // 동작에서 autoSpin/autoFire를 켜고 끔 =====

    /**
     * 오토 init: 실행 중인 OpMode를 직접 찾으므로 this 없이 RobotActions 안에서도 컴파일됨. 터렛 영점을 잡음.
     * 동맹은 Visualizer의 Alliance 토글이 만든 alliance 변수를 매 루프 읽음 (RobotActions에선 시작할 때 정해짐).
     */
    public static void autoStart(String turretName, String shooterName, String webcamName, Supplier<String> alliance) {
        attach((LinearOpMode) OpModeManagerImpl.getOpModeManagerOfActivity(AppUtil.getInstance().getActivity()).getActiveOpMode());
        autoAlliance = alliance;
        init(turretName, shooterName, webcamName, alliance.get(), true);
        countShots = false; // 오토엔 피드백이 없으니 쏜 횟수를 세지 않음 (세면 텔레옵 보정량만 줄어듦)
        telemetry.addLine("AutoShooter: " + allianceName().toUpperCase()); // Java 오토는 init 루프가 없어 여기서 한 번 보여 줌
        telemetry.update();
    }

    static String allianceName() {
        return firstId == 38 ? "blue" : "red";
    }

    static Supplier<String> autoAlliance;
    static boolean countShots;

    /** 피더 켜기/끄기. Visualizer 하드웨어 초기화 코드에서 지정 (예: on -> { intake.setPower(on ? 1 : 0); }) */
    public static Consumer<Boolean> feeder;
    static boolean autoSpin, autoFire, autoFeeding;

    /** 플라이휠 예열 (발사 위치로 가는 동안) */
    public static void autoSpin(boolean on) {
        autoSpin = on;
    }

    /** 연사 시작/끝. 끝나면 예열도 끔 */
    public static void autoFire(boolean on) {
        autoFire = on;
        if (!on) autoSpin = false;
    }

    public static void autoUpdate() {
        setAlliance(autoAlliance.get());
        aim();
        shooterUpdate(autoSpin || autoFire);
        boolean feed = feedOk(autoFire);
        // 바뀔 때만 알림: 흡입 동작이 같은 모터를 쓰는 동안 덮어쓰지 않도록
        if (feed != autoFeeding && feeder != null) feeder.accept(feed);
        autoFeeding = feed;
        showTelemetry(); // 생성된 오토 루프가 telemetry.update()를 부름
    }

    @ExportToBlocks(heading = "터렛 조준", comment = "매 루프 호출. CELL까지 수평 거리(inch), 못 보면 -1")
    public static double aim() {
        double turretNow = turret.getCurrentPosition() / TURRET_TICKS_PER_DEG;
        double headingNow = heading();
        remember(System.nanoTime(), turretNow, headingNow);
        List<AprilTagDetection> fresh = tags.getFreshDetections();
        if (fresh != null) { // null: 새 프레임 없음 → 이전 값 유지
            // 우리 CELL 2개 중 클러스터가 더 많이 보이는 쪽을 겨냥 (팁되면 내려간 CELL은 안 보임)
            String cell0 = LIB.lookupCluster(firstId).name, cell1 = LIB.lookupCluster(firstId + 4).name;
            AprilTagClusterDetection best = null;
            for (AprilTagDetection d : fresh) {
                if (!(d instanceof AprilTagClusterDetection) || d.ftcPose == null) continue;
                AprilTagClusterDetection c = (AprilTagClusterDetection) d;
                if (!c.metadata.name.equals(cell0) && !c.metadata.name.equals(cell1)) continue;
                if (best == null || c.percentClusterFound > best.percentClusterFound) best = c;
            }
            if (best == null) {
                lastRange = -1;
            } else {
                double[] rb = rangeBearing(best);
                lastRange = rb[0];
                double bearing = rb[1];
                int k = sampleAt(best.frameAcquisitionNanoTime);
                double target = fieldTargetFrom(histTurret[k], histHeading[k], bearing);
                // 데드밴드 1°: 작은 흔들림엔 목표를 안 바꿈
                if (Double.isNaN(fieldTarget) || Math.abs(AngleUnit.normalizeDegrees(target - fieldTarget)) >= 1.0) {
                    fieldTarget = target;
                }
            }
        }
        // 태그를 놓쳐도 로봇이 돈 만큼 반대로 돌려 마지막 CELL 방향을 유지
        if (mode == Mode.AIM && !Double.isNaN(fieldTarget)) {
            double goal = reachable(goalFrom(fieldTarget, headingNow), turretNow);
            turret.setTargetPosition((int) Math.round(goal * TURRET_TICKS_PER_DEG));
        }
        return lastRange;
    }

    @ExportToBlocks(heading = "슈터 제어", comment = "매 루프 호출. 켜면 거리에 맞는 RPM으로 회전",
            parameterLabels = {"켜기"})
    public static void shooterUpdate(boolean spin) {
        if (!spin) targetRpm = 0;
        else if (lastRange > 0) targetRpm = rpmFor(lastRange);
        else if (targetRpm <= 0) targetRpm = rpmFor(FALLBACK_DIST); // 태그를 한 번도 못 봄: 기본 거리로
        if (targetRpm <= 0) { shooter.setPower(0); status = "꺼짐"; return; }
        status = (ready() ? "준비됨" : String.format("가속 중 %.0f/%.0f", rpmNow(), targetRpm))
                + (lastRange > 0 ? "" : " · 태그 없음");
        double target = targetRpm * SHOOTER_TICKS_PER_REV / 60.0;
        double ff = (kS + kV * target) * (12.0 / battery.getVoltage());
        double boost = feeding ? FEED_BOOST : 0;
        shooter.setPower(Range.clip(ff + boost + kP * (target - shooter.getVelocity()), 0, 1));
    }

    @ExportToBlocks(heading = "발사 준비됨?", comment = "플라이휠이 목표 RPM ±3% 안이면 true")
    public static boolean ready() {
        if (targetRpm <= 0) return false;
        return Math.abs(rpmNow() - targetRpm) / targetRpm < READY_TOL;
    }

    @ExportToBlocks(heading = "발사 기록", comment = "공을 밀어 넣는 순간 호출 (피드백용 거리 저장)")
    public static void markShot() {
        recordShot();
    }

    @ExportToBlocks(heading = "연사 피드 허용?", comment = "매 루프 호출. true인 동안 피더를 돌림. 시작은 ±3%, 연사 중엔 ±8%까지",
            parameterLabels = {"발사 버튼"})
    public static boolean feedOk(boolean fireBtn) {
        if (!fireBtn) { feeding = false; return false; }
        if (targetRpm <= 0) { feeding = false; status = "대기 - 슈터 꺼짐 (켜기 필요)"; return false; }
        double err = Math.abs(rpmNow() - targetRpm) / targetRpm;
        // 터렛이 목표로 도는 중(하이브 팁, 반대쪽으로 회전)엔 피드 멈춤. 긴급정지 중엔 운전자가 조준
        boolean aimed = mode == Mode.STOPPED || Math.abs(turret.getTargetPosition() - turret.getCurrentPosition())
                < AIM_TOL_DEG * TURRET_TICKS_PER_DEG;
        if (!feeding) {
            if (err >= READY_TOL) { status = String.format("대기 - 가속 %.0f/%.0f", rpmNow(), targetRpm); return false; }
            if (!aimed) { status = "대기 - 조준 중"; return false; }
            feeding = true;
            recordShot(); // 연사 시작 = 발사 기록 (태그 없이 쏜 공은 학습 안 함)
        }
        // 너무 떨어지거나 조준이 벗어나면 잠깐 멈추고, 돌아오면 이어서 피드
        boolean ok = err < BURST_TOL && aimed;
        status = ok ? (lastRange > 0 ? "발사 중" : "발사 중 (태그 없음, 기본 RPM)")
                : (aimed ? "잠깐 멈춤 - 속도 회복" : "잠깐 멈춤 - 조준");
        return ok;
    }

    @ExportToBlocks(heading = "명중 피드백", comment = "매 루프 호출. 버튼을 누른 순간 한 번만 반영되고 바로 저장",
            parameterLabels = {"짧았음 버튼", "길었음 버튼"})
    public static void feedbackButtons(boolean shortBtn, boolean longBtn) {
        if (shortBtn && !prevShort) feedback(-1);
        if (longBtn && !prevLong) feedback(+1);
        prevShort = shortBtn; prevLong = longBtn;
    }

    @ExportToBlocks(heading = "마지막 피드백 취소", comment = "짧았음/길었음을 잘못 눌렀을 때. 한 번만 되돌리며, 계속 불러도 그대로")
    public static void undoFeedback() {
        if (undoRpm == null) return;
        rpm = undoRpm;
        undoRpm = null;
        save();
    }

    @ExportToBlocks(heading = "상태 표시", comment = "텔레메트리에 거리/RPM 추가 (telemetry.update는 블록에서)")
    public static void showTelemetry() {
        telemetry.addData("shooter", status);
        telemetry.addData("turret", "%s %.0f°  (%s)", mode == Mode.AIM ? "자동조준" : mode == Mode.HOME ? "영점" : "정지",
                turret.getCurrentPosition() / TURRET_TICKS_PER_DEG, allianceName().toUpperCase());
        telemetry.addData("range (in)", "%.1f", lastRange);
        telemetry.addData("rpm target/now", "%.0f / %.0f", targetRpm, rpmNow());
        telemetry.addData("table", Arrays.toString(rpm));
        telemetry.addData("shots", Arrays.toString(shots));
    }

    @ExportToBlocks(heading = "kS/kV 측정", comment = "별도 OpMode에서 start 후 한 번 호출 (약 13초, 플라이휠이 최고속으로 돎)")
    public static void calibrate() {
        double[] pw = {0.3, 0.45, 0.6, 0.75, 0.9};
        double sx = 0, sy = 0, sxx = 0, sxy = 0;
        for (double p : pw) {
            shooter.setPower(p);
            linearOpMode.sleep(2500);
            if (!linearOpMode.opModeIsActive()) break;
            double v = shooter.getVelocity();
            double p12 = p * battery.getVoltage() / 12.0;
            sx += v; sy += p12; sxx += v * v; sxy += v * p12;
        }
        shooter.setPower(0);
        int n = pw.length;
        kV = (n * sxy - sx * sy) / (n * sxx - sx * sx);
        kS = (sy - kV * sx) / n;
        // 재부팅하면 사라지므로 이 값을 위 상수에 옮겨 적을 것
        telemetry.addData("kS", "%.4f", kS);
        telemetry.addData("kV", "%.6f", kV);
        telemetry.update();
    }

    @ExportToBlocks(heading = "학습표 초기화", comment = "학습한 RPM 표를 기본값으로 되돌림")
    public static void resetTable() {
        rpm = DEFAULT_RPM.clone();
        shots = new double[DIST.length];
        save();
    }

    @ExportToBlocks(heading = "종료", comment = "OpMode 끝에서 호출")
    public static void close() {
        if (shooter != null) shooter.setPower(0);
        if (portal != null) portal.close();
    }

    // ===== 내부 =====
    /** {수평 거리(inch), 방향(도, +면 왼쪽)}. 위로 기울어진 카메라 기준을 수평으로 바꿈 */
    static double[] rangeBearing(AprilTagDetection d) {
        double p = Math.toRadians(CAMERA_PITCH_DEG);
        double x = d.ftcPose.x;
        double y = d.ftcPose.y * Math.cos(p) - d.ftcPose.z * Math.sin(p);
        return new double[] {Math.hypot(x, y), Math.toDegrees(Math.atan2(-x, y))};
    }

    static double rpmNow() {
        return shooter.getVelocity() * 60.0 / SHOOTER_TICKS_PER_REV;
    }

    /** 로봇 heading(도, 왼쪽 회전 +). Pinpoint의 heading만 새로 읽음 */
    static double heading() {
        if (pinpoint == null) return 0;
        pinpoint.update(GoBildaPinpointDriver.ReadData.ONLY_UPDATE_HEADING);
        return pinpoint.getHeading(AngleUnit.DEGREES);
    }

    static void remember(long ns, double turretDeg, double headingDeg) {
        histNs[histNext] = ns;
        histTurret[histNext] = turretDeg;
        histHeading[histNext] = headingDeg;
        histNext = (histNext + 1) % HISTORY;
    }

    /** 프레임을 찍은 시각 직전의 기록 칸. 시각을 모르거나 기록 범위 밖이면 가장 최근 (보정 없이 예전처럼) */
    static int sampleAt(long frameNs) {
        int newest = (histNext + HISTORY - 1) % HISTORY;
        for (int n = 0; n < HISTORY; n++) {
            int k = (newest - n + HISTORY) % HISTORY;
            if (histNs[k] == 0) break;
            if (histNs[k] <= frameNs) return k;
        }
        return newest;
    }

    /** 프레임 순간의 터렛 각도·heading과 bearing으로, 로봇이 돌아도 변하지 않는 CELL 방향 */
    static double fieldTargetFrom(double turretDeg, double headingDeg, double bearing) {
        return AngleUnit.normalizeDegrees(turretDeg - TURRET_SIGN * (bearing + headingDeg));
    }

    /** 지금 heading에서 그 CELL 방향을 보려면 필요한 터렛 각도 (-180~180) */
    static double goalFrom(double fieldTarget, double headingNow) {
        return AngleUnit.normalizeDegrees(fieldTarget + TURRET_SIGN * headingNow);
    }

    /** goal과 같은 방향(±360°) 중 회전 범위 안에서 지금 각도와 가장 가까운 것. 없으면 가까운 한계에서 대기 */
    static double reachable(double goal, double now) {
        double best = Double.NaN;
        for (int k = -1; k <= 1; k++) {
            double g = goal + 360 * k;
            if (g < TURRET_MIN_DEG || g > TURRET_MAX_DEG) continue;
            if (Double.isNaN(best) || Math.abs(g - now) < Math.abs(best - now)) best = g;
        }
        return Double.isNaN(best) ? Range.clip(goal, TURRET_MIN_DEG, TURRET_MAX_DEG) : best;
    }

    static double rpmFor(double d) {
        int i = seg(d);
        return rpm[i] + (rpm[i + 1] - rpm[i]) * frac(d, i);
    }

    /** 쏜 거리를 기록하고, 가까운 두 칸의 횟수를 거리 비율대로 올림 */
    static void recordShot() {
        lastShotDist = lastRange;
        if (lastShotDist <= 0 || !countShots) return;
        int i = seg(lastShotDist);
        double t = frac(lastShotDist, i);
        shots[i] += 1 - t;
        shots[i + 1] += t;
        save();
    }

    /** 많이 쏜 칸일수록 작게: STEP_START × HALF / (HALF + 횟수), 최소 STEP_MIN */
    static double stepFor(int k) {
        return Math.max(STEP_MIN, STEP_START * HALF_SHOTS / (HALF_SHOTS + shots[k]));
    }

    /** result: -1 짧음, +1 김 */
    static void feedback(int result) {
        if (lastShotDist <= 0) return; // 태그를 못 본 상태에서 쏜 공은 학습 안 함
        undoRpm = rpm.clone();
        int i = seg(lastShotDist);
        double t = frac(lastShotDist, i);
        rpm[i] -= result * stepFor(i) * (1 - t);
        rpm[i + 1] -= result * stepFor(i + 1) * t;
        for (int k = 1; k < rpm.length; k++) rpm[k] = Math.max(rpm[k], rpm[k - 1]); // 멀수록 RPM 큼
        save();
    }

    static int seg(double d) {
        for (int i = 0; i < DIST.length - 2; i++) if (d < DIST[i + 1]) return i;
        return DIST.length - 2;
    }

    static double frac(double d, int i) {
        return Range.clip((d - DIST[i]) / (DIST[i + 1] - DIST[i]), 0, 1);
    }

    static File file() {
        return AppUtil.getInstance().getSettingsFile("shots.csv");
    }

    static void save() {
        ReadWriteFile.writeFile(file(), csv(rpm) + "\n" + csv(shots));
    }

    static String csv(double[] a) {
        return Arrays.toString(a).replaceAll("[\\[\\] ]", "");
    }

    static void load() {
        rpm = DEFAULT_RPM.clone();
        shots = new double[DIST.length];
        String[] lines;
        try {
            lines = ReadWriteFile.readFile(file()).trim().split("\n");
            rpm = parse(lines[0]);
        } catch (Exception e) { // 파일 없음/깨짐/거리 칸 수 변경 → 기본값
            return;
        }
        try {
            shots = parse(lines[1]);
        } catch (Exception e) { // 예전 파일엔 횟수 줄이 없음 → 학습한 RPM은 살리고 횟수만 0부터
        }
    }

    static double[] parse(String line) {
        String[] s = line.trim().split(",");
        if (s.length != DIST.length) throw new IllegalArgumentException("칸 수 불일치");
        double[] r = new double[s.length];
        for (int i = 0; i < r.length; i++) r[i] = Double.parseDouble(s[i]);
        return r;
    }
}
