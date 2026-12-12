package com.clonex.engine.reflect

import java.lang.reflect.Field
import java.lang.reflect.Method

/** Gizli API'lere guvenli yansima yardimcilari. HiddenApi.init() sonrasi kullanilmalidir. */
object Refl {
    fun clazz(name: String): Class<*>? = try { Class.forName(name) } catch (_: Throwable) { null }

    fun field(c: Class<*>, name: String): Field? {
        var k: Class<*>? = c
        while (k != null) {
            try {
                return k.getDeclaredField(name).apply { isAccessible = true }
            } catch (_: NoSuchFieldException) {
            } catch (_: Throwable) { return null }
            k = k.superclass
        }
        return null
    }

    /** Ada degil TIPE gore alan bulur: surumler arasi alan adi degisikliklerine dayanikli. */
    fun fieldByType(c: Class<*>, type: Class<*>, index: Int = 0): Field? {
        var k: Class<*>? = c
        var seen = 0
        while (k != null) {
            for (f in k.declaredFields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                if (type.isAssignableFrom(f.type)) {
                    if (seen == index) return f.apply { isAccessible = true }
                    seen++
                }
            }
            k = k.superclass
        }
        return null
    }

    fun get(obj: Any?, c: Class<*>, name: String): Any? = try { field(c, name)?.get(obj) } catch (_: Throwable) { null }
    fun get(obj: Any, name: String): Any? = get(obj, obj.javaClass, name)

    fun set(obj: Any?, c: Class<*>, name: String, value: Any?): Boolean = try {
        val f = field(c, name) ?: return false
        f.set(obj, value); true
    } catch (_: Throwable) { false }

    fun set(obj: Any, name: String, value: Any?): Boolean = set(obj, obj.javaClass, name, value)

    fun getStatic(c: Class<*>, name: String): Any? = get(null, c, name)

    fun method(c: Class<*>, name: String, vararg params: Class<*>): Method? {
        var k: Class<*>? = c
        while (k != null) {
            try {
                return k.getDeclaredMethod(name, *params).apply { isAccessible = true }
            } catch (_: NoSuchMethodException) {
            } catch (_: Throwable) { return null }
            k = k.superclass
        }
        return null
    }

    /** Ada ve arguman sayisina/tipine gore ilk uygun metodu bulur (imza surumler arasi degisebilir). */
    fun findMethod(c: Class<*>, name: String, argc: Int = -1): Method? {
        var k: Class<*>? = c
        while (k != null) {
            for (m in k.declaredMethods) {
                if (m.name == name && (argc < 0 || m.parameterTypes.size == argc)) return m.apply { isAccessible = true }
            }
            k = k.superclass
        }
        return null
    }

    fun call(obj: Any?, c: Class<*>, name: String, vararg args: Any?): Any? {
        val m = findMethodFor(c, name, args) ?: throw NoSuchMethodException("${c.name}.$name/${args.size}")
        try {
            return m.invoke(obj, *args)
        } catch (e: java.lang.reflect.InvocationTargetException) {
            throw e.targetException
        }
    }

    fun call(obj: Any, name: String, vararg args: Any?): Any? = call(obj, obj.javaClass, name, *args)

    private fun findMethodFor(c: Class<*>, name: String, args: Array<out Any?>): Method? {
        var k: Class<*>? = c
        while (k != null) {
            for (m in k.declaredMethods) {
                if (m.name != name || m.parameterTypes.size != args.size) continue
                if (compatible(m.parameterTypes, args)) return m.apply { isAccessible = true }
            }
            k = k.superclass
        }
        return null
    }

    private fun compatible(params: Array<Class<*>>, args: Array<out Any?>): Boolean {
        for (i in params.indices) {
            val a = args[i]
            val p = params[i]
            if (a == null) { if (p.isPrimitive) return false else continue }
            if (!box(p).isInstance(a)) return false
        }
        return true
    }

    fun box(p: Class<*>): Class<*> = when (p) {
        java.lang.Integer.TYPE -> Integer::class.java
        java.lang.Long.TYPE -> java.lang.Long::class.java
        java.lang.Boolean.TYPE -> java.lang.Boolean::class.java
        java.lang.Float.TYPE -> java.lang.Float::class.java
        java.lang.Double.TYPE -> java.lang.Double::class.java
        java.lang.Short.TYPE -> java.lang.Short::class.java
        java.lang.Byte.TYPE -> java.lang.Byte::class.java
        java.lang.Character.TYPE -> Character::class.java
        else -> p
    }

    fun newInstance(c: Class<*>, vararg args: Any?): Any {
        for (ctor in c.declaredConstructors) {
            if (ctor.parameterTypes.size == args.size && compatible(ctor.parameterTypes, args)) {
                ctor.isAccessible = true
                try { return ctor.newInstance(*args) } catch (e: java.lang.reflect.InvocationTargetException) { throw e.targetException }
            }
        }
        throw NoSuchMethodException("${c.name}.<init>/${args.size}")
    }
}
