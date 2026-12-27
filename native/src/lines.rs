//! Sparse index for UTF-8 files. Offsets and header fields are little-endian u64.
use super::{pump, status, stream};
use std::ffi::c_void;
use std::fs::File;
use std::io::{self, BufWriter, Read, Seek, SeekFrom, Write};
use std::os::unix::fs::MetadataExt;

const STRIDE: u64 = 256;
const MAGIC: &[u8; 8] = b"BASEIDX1";
const HEADER: u64 = 8 + 7 * 8 + 8;
const STALE: i32 = 116;

fn signature(file: &File) -> io::Result<[u64; 7]> {
    let m = file.metadata()?;
    if !m.is_file() {
        return Err(io::Error::from_raw_os_error(22));
    }
    Ok([m.dev(), m.ino(), m.len(), m.mtime() as u64, m.mtime_nsec() as u64,
        m.ctime() as u64, m.ctime_nsec() as u64])
}

fn build(mut file: File, mut index: File) -> io::Result<i64> {
    let id = signature(&file)?;
    if id[..2] == signature(&index)?[..2] {
        return Err(io::Error::from_raw_os_error(22));
    }
    file.rewind()?;
    index.rewind()?;
    index.set_len(0)?;
    let mut out = BufWriter::new(index);
    out.write_all(MAGIC)?;
    for field in id {
        out.write_all(&field.to_le_bytes())?;
    }
    out.write_all(&0u64.to_le_bytes())?;
    let (mut offset, mut lines) = (0u64, 1u64);
    pump(&mut file, |bytes| {
        for &byte in bytes {
            offset += 1;
            if byte == b'\n' {
                if lines % STRIDE == 0 {
                    out.write_all(&offset.to_le_bytes())?;
                }
                lines += 1;
            }
        }
        Ok(())
    })?;
    if signature(&file)? != id {
        return Err(io::Error::from_raw_os_error(STALE));
    }
    out.seek(SeekFrom::Start(HEADER - 8))?;
    out.write_all(&lines.to_le_bytes())?;
    out.flush()?;
    Ok(lines as i64)
}

fn number(index: &mut File) -> io::Result<u64> {
    let mut buf = [0; 8];
    index.read_exact(&mut buf)?;
    Ok(u64::from_le_bytes(buf))
}

// Query 0 returns the line count. Other queries return byte offsets, starting at line 1.
fn lookup(mut file: File, mut index: File, line: i64) -> io::Result<i64> {
    let stale = || io::Error::from_raw_os_error(STALE);
    let id = signature(&file)?;
    if index.metadata()?.len() < HEADER { return Err(stale()); }
    index.rewind()?;
    let mut magic = [0; 8];
    index.read_exact(&mut magic)?;
    if &magic != MAGIC { return Err(stale()); }
    for value in id {
        if number(&mut index)? != value { return Err(stale()); }
    }
    let count = number(&mut index)?;
    if count == 0 || count > id[2] + 1 ||
        index.metadata()?.len() != HEADER + ((count - 1) / STRIDE) * 8 {
        return Err(stale());
    }
    if line == 0 { return Ok(count as i64); }
    if line < 0 || line as u64 > count { return Err(io::Error::from_raw_os_error(34)); }
    let block = (line as u64 - 1) / STRIDE;
    let mut offset = 0;
    if block > 0 {
        index.seek(SeekFrom::Start(HEADER + (block - 1) * 8))?;
        offset = number(&mut index)?;
        if offset == 0 || offset > id[2] { return Err(stale()); }
    }
    let mut remaining = (line as u64 - 1) % STRIDE;
    file.seek(SeekFrom::Start(offset))?;
    let mut buf = [0; 16384];
    while remaining > 0 {
        let n = file.read(&mut buf)?;
        if n == 0 { return Err(stale()); }
        for &byte in &buf[..n] {
            offset += 1;
            if byte == b'\n' {
                remaining -= 1;
                if remaining == 0 { break; }
            }
        }
    }
    Ok(offset as i64)
}

#[no_mangle]
pub extern "C" fn base_index(src: i32, dst: i32) -> i64 {
    status(|| build(stream(src)?, stream(dst)?))
}

#[no_mangle]
pub extern "C" fn base_line(src: i32, idx: i32, line: i64) -> i64 {
    status(|| lookup(stream(src)?, stream(idx)?, line))
}

#[no_mangle]
pub extern "system" fn Java_dev_base_NativeCore_indexFile(
    _: *mut c_void, _: *mut c_void, src: i32, dst: i32,
) -> i64 { base_index(src, dst) }

#[no_mangle]
pub extern "system" fn Java_dev_base_NativeCore_lineOffset(
    _: *mut c_void, _: *mut c_void, src: i32, idx: i32, line: i64,
) -> i64 { base_line(src, idx, line) }

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn boundaries_and_invalidation() {
        let dir = std::env::temp_dir().join(format!("base-lines-{}", std::process::id()));
        std::fs::create_dir(&dir).unwrap();
        let data = dir.join("data");
        let index = dir.join("index");
        let row = "Строка\r\n";
        std::fs::write(&data, row.repeat(35000)).unwrap();
        let source = || File::open(&data).unwrap();
        let query = |line| lookup(source(), File::open(&index).unwrap(), line);
        assert_eq!(build(source(), File::create(&index).unwrap()).unwrap(), 35001);
        assert_eq!(query(0).unwrap(), 35001);
        for n in [1, 256, 257, 35000, 35001] {
            assert_eq!(query(n).unwrap(), (n - 1) * row.len() as i64);
        }
        assert_eq!(query(35002).unwrap_err().raw_os_error(), Some(34));
        std::fs::write(&data, "abc").unwrap();
        assert_eq!(query(1).unwrap_err().raw_os_error(), Some(STALE));
        std::fs::remove_dir_all(dir).unwrap();
    }
}
