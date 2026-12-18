package app.crimera.patches.newx;

import com.android.tools.smali.dexlib2.DexFileFactory;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.iface.instruction.*;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * 用修补后的 APK 验证实际生成的 DEX。仅在本地提供输入，无需提交 APK。
 * java -cp morphe-desktop-all.jar VerifyHomeAndVideo.java patched.apk
 */
public final class VerifyHomeAndVideo {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void checkJump(List<Instruction> code, int from, int to, Opcode opcode) {
        Instruction branch = code.get(from);
        check(branch.getOpcode() == opcode, "分支方向错误");
        int distance = code.subList(from, to).stream().mapToInt(Instruction::getCodeUnits).sum();
        check(((OffsetInstruction) branch).getCodeOffset() == distance, "分支目标错误");
    }

    public static void main(String[] args) throws Exception {
        var dex = DexFileFactory.loadDexContainer(new File(args[0]), Opcodes.getDefault());
        int header = 0, logo = 0, persistent = 0, inline = 0, viewer = 0;
        for (String entry : dex.getDexEntryNames()) {
            for (var owner : dex.getEntry(entry).getDexFile().getClasses()) {
                String type = owner.getType();
                if (!type.startsWith("Lcom/x/home/tabbed/") && !type.startsWith("Lcom/x/media/")) continue;
                for (var method : owner.getMethods()) {
                    if (method.getImplementation() == null) continue;
                    List<Instruction> code = new ArrayList<>();
                    method.getImplementation().getInstructions().forEach(code::add);
                    for (int i = 0; i < code.size(); i++) {
                        if (!(code.get(i) instanceof ReferenceInstruction ref)
                                || !(ref.getReference() instanceof StringReference key)) continue;
                        switch (key.getString()) {
                            case "newx.timeline.hide_home_header" -> {
                                int end = code.size() - 2;
                                checkJump(code, i + 3, end, Opcode.IF_NEZ);
                                check(i > 0 && code.get(i - 1).getOpcode().name.startsWith("invoke-static")
                                        && code.get(end).getOpcode() == Opcode.SGET_OBJECT
                                        && code.get(end + 1).getOpcode() == Opcode.RETURN_OBJECT, "整栏未保留测量");
                                header++;
                            }
                            case "newx.timeline.hide_home_logo" -> {
                                checkJump(code, i + 3, i + 5, Opcode.IF_NEZ);
                                check(code.get(i + 4).getOpcode().name.startsWith("invoke-static"), "未跳过独立标志调用");
                                logo++;
                            }
                            case "newx.post_actions_media.default_video_speed" -> {
                                if (!type.startsWith("Lcom/x/media/playback/")) {
                                    checkJump(code, i + 5, i + 7, Opcode.IF_EQZ);
                                    check(code.get(i - 1).getOpcode() == Opcode.SGET_OBJECT, "全屏默认枚举丢失");
                                    int dest = ((OneRegisterInstruction) code.get(i - 1)).getRegisterA();
                                    check(((OneRegisterInstruction) code.get(i + 6)).getRegisterA() == dest,
                                            "全屏初始倍速寄存器不匹配");
                                    viewer++;
                                    continue;
                                }
                                boolean isInline = type.startsWith("Lcom/x/media/playback/ui/");
                                int ctor = i + (isInline ? 9 : 7);
                                checkJump(code, i + 5, ctor, Opcode.IF_EQZ);
                                check(code.get(ctor).getOpcode() == Opcode.INVOKE_DIRECT_RANGE, "原始构造调用丢失");
                                var call = (RegisterRangeInstruction) code.get(ctor);
                                int rate = ((OneRegisterInstruction) code.get(i + (isInline ? 7 : 6))).getRegisterA();
                                check(rate == call.getStartRegister() + 5, "写入错误的倍速参数");
                                if (isInline) {
                                    int mask = call.getStartRegister() + call.getRegisterCount() - 1;
                                    var replacement = (NarrowLiteralInstruction) code.get(i + 8);
                                    check(((OneRegisterInstruction) replacement).getRegisterA() == mask, "默认参数位置错误");
                                    int original = -1;
                                    for (int k = i - 1; k >= 0; k--) {
                                        if (code.get(k) instanceof OneRegisterInstruction r && r.getRegisterA() == mask
                                                && code.get(k) instanceof NarrowLiteralInstruction n) {
                                            original = n.getNarrowLiteral();
                                            break;
                                        }
                                    }
                                    check(original != -1 && (original ^ replacement.getNarrowLiteral()) == 8
                                            && (original & 8) != 0, "应仅清除默认倍速位");
                                    inline++;
                                } else {
                                    persistent++;
                                }
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("header=%d logo=%d persistent=%d inline=%d viewer=%d%n", header, logo, persistent, inline, viewer);
        check(header == 1 && logo == 1 && persistent == 1 && inline == 2 && viewer == 1, "补丁命中数异常");
    }
}
