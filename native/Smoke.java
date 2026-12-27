import java.lang.reflect.Method;

// Exercise the actual Kotlin declaration using the host build of the same Rust crate.
class Smoke {
    public static void main(String[] args) throws Exception {
        Class<?> core = Class.forName("dev.base.NativeCore");
        Object instance = core.getField("INSTANCE").get(null);
        Method crc = core.getDeclaredMethod("crc32", int.class);
        Method copy = core.getDeclaredMethod("copy", int.class, int.class);
        crc.setAccessible(true);
        copy.setAccessible(true);
        if (!crc.invoke(instance, 0).equals(0xcbf43926L)) throw new AssertionError("CRC32");
        if (!copy.invoke(instance, -1, 1).equals(-9L)) throw new AssertionError("EBADF");
    }
}
