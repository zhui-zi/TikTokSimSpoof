package dev.simspoof.tiktok.hook

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XC_MethodReplacement
import de.robv.android.xposed.XposedBridge
import de.robv.android.xposed.XposedHelpers
import java.lang.reflect.Method
import java.util.Enumeration
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reconfigures TikTok's own save action instead of starting another activity.
 */
internal object NativeDownloadHook {
    private const val TAG = "SimSpoof"
    private const val TARGET_CLASS_SUFFIX = ".ACLCommonShare"

    private val installed = AtomicBoolean(false)
    private val watcherInstalled = AtomicBoolean(false)

    fun install(classLoader: ClassLoader) {
        if (findAndHook(classLoader)) return

        installLateClassWatcher()
        XposedBridge.log("$TAG: ACLCommonShare not loaded yet; native download watcher installed")
    }

    private fun findAndHook(classLoader: ClassLoader): Boolean {
        if (installed.get()) return true

        return runCatching {
            val pathList = XposedHelpers.getObjectField(classLoader, "pathList")
            val elements = XposedHelpers.getObjectField(pathList, "dexElements") as Array<*>

            for (element in elements) {
                if (element == null) continue
                val dexFile = runCatching {
                    XposedHelpers.getObjectField(element, "dexFile")
                }.getOrNull() ?: continue
                @Suppress("UNCHECKED_CAST")
                val entries = XposedHelpers.callMethod(dexFile, "entries") as Enumeration<String>

                while (entries.hasMoreElements()) {
                    val className = entries.nextElement()
                    if (!className.endsWith(TARGET_CLASS_SUFFIX)) continue

                    val targetClass = XposedHelpers.findClass(className, classLoader)
                    if (hookTargetClass(targetClass)) return true
                }
            }
            false
        }.getOrElse {
            XposedBridge.log("$TAG: native download class scan failed: ${it.message}")
            false
        }
    }

    private fun installLateClassWatcher() {
        if (!watcherInstalled.compareAndSet(false, true)) return

        XposedBridge.hookAllMethods(
            ClassLoader::class.java,
            "loadClass",
            object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (installed.get()) return
                    val loadedClass = param.result as? Class<*> ?: return
                    if (!loadedClass.name.endsWith(TARGET_CLASS_SUFFIX)) return
                    runCatching { hookTargetClass(loadedClass) }
                        .onFailure {
                            XposedBridge.log("$TAG: late native download hook failed: ${it.message}")
                        }
                }
            }
        )
    }

    private fun hookTargetClass(targetClass: Class<*>): Boolean {
        val transcodeMethod = findIntGetter(targetClass, "getTranscode")

        if (!installed.compareAndSet(false, true)) return true

        return runCatching {
            XposedBridge.hookMethod(transcodeMethod, XC_MethodReplacement.returnConstant(1))
            XposedBridge.log(
                "$TAG: native TikTok download hook installed on ${targetClass.name}; " +
                    "watermark and generated outro disabled"
            )
            true
        }.getOrElse {
            installed.set(false)
            throw it
        }
    }

    private fun findIntGetter(targetClass: Class<*>, name: String): Method =
        targetClass.declaredMethods.firstOrNull {
            it.name == name && it.parameterTypes.isEmpty() && it.returnType == Int::class.javaPrimitiveType
        } ?: throw NoSuchMethodException("${targetClass.name}.$name()")
}
