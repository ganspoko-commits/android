//! Shared C and JNI interface. Callers own the original descriptors and their offsets.
#[cfg(target_os = "android")]
mod gpu;
mod lines;
use std::ffi::{c_int, c_ulong, c_void};
use std::fs::File;
use std::io::{self, Read, Write};
use std::os::fd::FromRawFd;

#[link(name = "z")]
extern "C" {
    fn crc32(crc: c_ulong, buf: *const u8, len: u32) -> c_ulong;
    fn dup(fd: c_int) -> c_int;
}

fn stream(fd: i32) -> io::Result<File> {
    // dup gives us a separate descriptor without taking ownership from ART or Python.
    let owned = unsafe { dup(fd) };
    if owned < 0 {
        return Err(io::Error::last_os_error());
    }
    Ok(unsafe { File::from_raw_fd(owned) })
}

fn pump(mut source: impl Read, mut consume: impl FnMut(&[u8]) -> io::Result<()>) -> io::Result<i64> {
    let mut buffer = vec![0; 128 * 1024];
    let mut total = 0i64;
    loop {
        match source.read(&mut buffer) {
            Ok(0) => return Ok(total),
            Ok(n) => {
                consume(&buffer[..n])?;
                total = total.checked_add(n as i64).ok_or_else(|| io::Error::other("size overflow"))?;
            }
            Err(e) if e.kind() == io::ErrorKind::Interrupted => continue,
            Err(e) => return Err(e),
        }
    }
}

fn status(op: impl FnOnce() -> io::Result<i64> + std::panic::UnwindSafe) -> i64 {
    match std::panic::catch_unwind(op) {
        Ok(Ok(value)) => value,
        Ok(Err(err)) => -i64::from(err.raw_os_error().unwrap_or(5)),
        Err(_) => -5,
    }
}

#[no_mangle]
pub extern "C" fn base_copy(src: i32, dst: i32) -> i64 {
    status(|| {
        let input = stream(src)?;
        let mut output = stream(dst)?;
        let a = input.metadata()?;
        let b = output.metadata()?;
        use std::os::unix::fs::MetadataExt;
        if a.is_file() && a.dev() == b.dev() && a.ino() == b.ino() {
            return Err(io::Error::from_raw_os_error(22));
        }
        pump(input, |chunk| output.write_all(chunk))
    })
}

#[no_mangle]
pub extern "C" fn base_crc32(src: i32) -> i64 {
    status(|| {
        let mut sum = 0;
        pump(stream(src)?, |bytes| {
            // The input slice is valid throughout the call and bounded by the pump buffer.
            sum = unsafe { crc32(sum, bytes.as_ptr(), bytes.len() as u32) };
            Ok(())
        })?;
        Ok(sum as i64)
    })
}

#[no_mangle]
pub extern "system" fn Java_dev_base_NativeCore_copy(
    _: *mut c_void, _: *mut c_void, src: i32, dst: i32,
) -> i64 {
    base_copy(src, dst)
}

#[no_mangle]
pub extern "system" fn Java_dev_base_NativeCore_crc32(
    _: *mut c_void, _: *mut c_void, src: i32,
) -> i64 {
    base_crc32(src)
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::os::fd::AsRawFd;

    #[test]
    fn large_stream() {
        let size = (1_u64 << 32) + 77;
        let mut seen = 0;
        let n = pump(io::repeat(7).take(size), |chunk| {
            seen += chunk.len() as u64;
            Ok(())
        }).unwrap();
        assert_eq!((n, seen), (size as i64, size));
    }

    #[test]
    fn pipe_checksum_and_ownership() {
        let (mut writer, mut reader) = std::os::unix::net::UnixStream::pair().unwrap();
        writer.write_all(b"123456789").unwrap();
        drop(writer);
        assert_eq!(base_crc32(reader.as_raw_fd()), 0xcbf43926);
        assert_eq!(reader.read(&mut [0]).unwrap(), 0);
    }

    #[test]
    fn errors() {
        assert_eq!(base_copy(-1, -1), -9);
        let file = File::open("Cargo.toml").unwrap();
        assert_eq!(base_copy(file.as_raw_fd(), file.as_raw_fd()), -22);
    }
}
