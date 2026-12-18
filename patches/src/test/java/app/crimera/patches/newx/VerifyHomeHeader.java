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
 * Run against a locally patched NewX APK to verify the generated DEX instructions.
 * java -cp morphe-desktop-all.jar VerifyHomeHeader.java patched.apk
 */
public final class VerifyHomeHeader {
    private static void check(boolean ok, String message) {
        if (!ok) throw new AssertionError(message);
    }

    private static void checkJump(List<Instruction> code, int from, int to, Opcode opcode) {
        Instruction branch = code.get(from);
        check(branch.getOpcode() == opcode, "Unexpected branch opcode");
        int distance = code.subList(from, to).stream().mapToInt(Instruction::getCodeUnits).sum();
        check(((OffsetInstruction) branch).getCodeOffset() == distance, "Unexpected branch target");
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) throw new IllegalArgumentException("Usage: VerifyHomeHeader <patched.apk>");
        var dex = DexFileFactory.loadDexContainer(new File(args[0]), Opcodes.getDefault());
        int header = 0, logo = 0;
        for (String entry : dex.getDexEntryNames()) {
            for (var owner : dex.getEntry(entry).getDexFile().getClasses()) {
                String type = owner.getType();
                if (!type.startsWith("Lcom/x/home/tabbed/")) continue;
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
                                        && code.get(end + 1).getOpcode() == Opcode.RETURN_OBJECT, "Header measurement must be preserved");
                                header++;
                            }
                            case "newx.timeline.hide_home_logo" -> {
                                checkJump(code, i + 3, i + 5, Opcode.IF_NEZ);
                                check(code.get(i + 4).getOpcode().name.startsWith("invoke-static"), "Expected the logo call to be skipped");
                                logo++;
                            }
                        }
                    }
                }
            }
        }
        System.out.printf("header=%d logo=%d%n", header, logo);
        check(header == 1 && logo == 1, "Unexpected patch site count");
    }
}
