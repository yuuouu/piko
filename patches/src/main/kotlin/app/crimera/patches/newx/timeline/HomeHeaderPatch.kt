package app.crimera.patches.newx.timeline

import app.crimera.patches.common.parameterDescriptors
import app.crimera.patches.common.requireExactlyOne
import app.crimera.patches.common.scopedMatchAll
import app.crimera.patches.newx.settings.Categories
import app.crimera.patches.newx.settings.Groups
import app.crimera.patches.newx.settings.newXSettings
import app.crimera.patches.newx.utils.Constants.COMPATIBILITY_NEW_X
import app.crimera.patches.newx.utils.unsupportedOnMount
import app.crimera.patches.settings.branchIfEnabled
import app.crimera.patches.settings.group
import app.crimera.patches.settings.settingStrings
import app.crimera.patches.settings.toggle
import app.morphe.patcher.Fingerprint
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.patch
import app.morphe.patcher.string
import app.morphe.patcher.util.getReference
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

private const val HOME = "Lcom/x/home/tabbed/"
private const val REFRESH = "${HOME}refresh/"
private const val MODIFIER = "Landroidx/compose/ui/Modifier;"
private const val COMPOSER = "Landroidx/compose/runtime/Composer;"

private object HomeTitleFingerprint : Fingerprint(
    definingClass = HOME,
    returnType = "V",
    filters = listOf(string("home_navigation_bar_title")),
    custom = { method, _ ->
        val parameters = method.parameterDescriptors()
        AccessFlags.STATIC.isSet(method.accessFlags) &&
            parameters.any { it.startsWith(REFRESH) } &&
            parameters.takeLast(3) == listOf(MODIFIER, COMPOSER, "I")
    },
)

// Keep Scaffold measurement, insets and nested scrolling. Skip only the content after the status bar spacer.
private object HomeHeaderContentFingerprint : Fingerprint(
    definingClass = HOME,
    name = "invoke",
    returnType = "Ljava/lang/Object;",
    custom = { method, _ ->
        method.parameterTypes.size == 4 && method.instructions.any {
            it.getReference<MethodReference>()?.definingClass?.startsWith("Lcom/x/spaces/ui/home/") == true
        }
    },
)

@Suppress("unused")
val newXHomeHeaderPatch = patch(
    name = "NewX: Customize home header",
    description = "Hide the X logo or the entire header on the home timeline.",
) {
    unsupportedOnMount()
    compatibleWith(COMPATIBILITY_NEW_X)
    category("NewX patches")

    val (hideLogo, hideHeader) = newXSettings {
        category(Categories.TIMELINE) {
            group(Groups.TIMELINE_TABS) {
                val logo = toggle(
                    id = "newx.timeline.hide_home_logo",
                    strings = settingStrings("piko_newx_hide_home_logo"),
                    order = 160,
                    defaultValue = false,
                    rebootApp = true,
                )
                val header = toggle(
                    id = "newx.timeline.hide_home_header",
                    strings = settingStrings("piko_newx_hide_home_header"),
                    order = 170,
                    defaultValue = false,
                    rebootApp = true,
                )
                logo to header
            }
        }
    }

    execute {
        val title = requireExactlyOne("NewX home title", HomeTitleFingerprint.scopedMatchAll()).method
        val header = requireExactlyOne(
            "NewX home header content",
            HomeHeaderContentFingerprint.scopedMatchAll().filter { match ->
                match.originalMethod.instructions.any { it.getReference<MethodReference>() == title }
            },
        ).method
        val content = header.instructions
        val spacer = requireExactlyOne(
            "NewX status bar spacer",
            content.indices.filter { i ->
                val call = content[i].getReference<MethodReference>() ?: return@filter false
                call.definingClass.startsWith("Landroidx/compose/foundation/layout/") &&
                    call.returnType == "V" && call.parameterTypes == listOf(MODIFIER, COMPOSER, "I")
            },
        )
        val end = requireExactlyOne(
            "NewX home header result",
            content.indices.filter { i ->
                content[i].opcode == Opcode.SGET_OBJECT &&
                    content[i].getReference<FieldReference>()?.type == "Lkotlin/Unit;" &&
                    content.getOrNull(i + 1)?.opcode == Opcode.RETURN_OBJECT
            },
        )
        check((spacer + 1 until end).any { content[it].getReference<MethodReference>() == title })
        // Skip the logo and refresh animation while retaining the avatar and the scroll-to-top target.
        val body = title.instructions
        val logo = requireExactlyOne(
            "NewX home logo call",
            body.indices.filter { index ->
                val instruction = body[index]
                val call = instruction.getReference<MethodReference>() ?: return@filter false
                val args = call.parameterTypes.map(CharSequence::toString)
                instruction.opcode in listOf(Opcode.INVOKE_STATIC, Opcode.INVOKE_STATIC_RANGE) &&
                    call.returnType == "V" && args.size == 5 && args[0] == "Z" &&
                    args[1].startsWith(REFRESH) && args.takeLast(3) == listOf(MODIFIER, COMPOSER, "I")
            },
        )
        hideLogo.branchIfEnabled(title, logo, body[logo + 1])
        hideHeader.branchIfEnabled(header, spacer + 1, content[end])
    }
}
