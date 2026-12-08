//! UDIF disk images (an IPSW's rootfs or ramdisk .dmg) without hdiutil: the koly trailer locates the plist; each
//! blkx entry's mish table maps runs of sectors to raw, zero-fill, zlib or ADC chunks of the data fork. And the raw
//! HFS+ volume out of a rootfs DMG: the Apple_HFS(X) partition of its Apple Partition Map.
//!
//! ```ignore
//! udif::extract_rootfs(&rootfs_dmg, &raw_volume)?;
//! let image = UdifImage::open(&dmg)?;
//! let head = image.read(0, 64)?;                      // the partition map
//! image.write_to(&file, start..start + count)?;       // a partition, at offset 0 of the file
//! ```
use crate::error::Result;
use crate::posio;
use plist::Value;
use std::fs::File;
use std::io::{Read, Seek, SeekFrom};
use std::ops::Range;
use std::path::{Path, PathBuf};
use std::sync::Mutex;
use std::sync::atomic::{AtomicBool, Ordering};

#[derive(Debug, Clone, Copy, PartialEq, Eq)]
enum Kind {
    Zero,
    Raw,
    Zlib,
    Adc,
}

#[derive(Debug, Clone, Copy)]
struct Chunk {
    kind: Kind,
    /// First output sector.
    sector: u64,
    sectors: u64,
    /// In the file.
    offset: u64,
    length: u64,
}

pub struct UdifImage {
    path: PathBuf,
    pub sector_count: u64,
    /// By output sector.
    chunks: Vec<Chunk>,
}

fn be32(b: &[u8], o: usize) -> u32 {
    u32::from_be_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]])
}

fn be64(b: &[u8], o: usize) -> u64 {
    (be32(b, o) as u64) << 32 | be32(b, o + 4) as u64
}

fn le32(b: &[u8], o: usize) -> u32 {
    u32::from_le_bytes([b[o], b[o + 1], b[o + 2], b[o + 3]])
}

fn le64(b: &[u8], o: usize) -> u64 {
    (le32(b, o + 4) as u64) << 32 | le32(b, o) as u64
}

impl UdifImage {
    pub fn open(path: &Path) -> Result<UdifImage> {
        let name = path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default();
        let mut f = File::open(path).map_err(|e| crate::internal!("{}: {e}", path.display()))?;
        let end = f.seek(SeekFrom::End(0))?;
        if end < 512 {
            return Err(crate::unsupported!("{name}: not a UDIF image"));
        }
        let mut koly = [0u8; 512];
        f.seek(SeekFrom::Start(end - 512))?;
        f.read_exact(&mut koly)?;
        if !koly.starts_with(b"koly") {
            return Err(crate::unsupported!("{name}: no koly trailer (not a UDIF image)"));
        }
        let data_fork = be64(&koly, 0x18);
        let xml_offset = be64(&koly, 0xD8);
        let xml_length_u64 = be64(&koly, 0xE0);
        let sector_count = be64(&koly, 0x1EC);
        let trailer_start = end - 512;
        let xml_end = xml_offset.checked_add(xml_length_u64)
            .ok_or_else(|| crate::unsupported!("{name}: XML bounds overflow"))?;
        let xml_length = usize::try_from(xml_length_u64)
            .map_err(|_| crate::unsupported!("{name}: XML is too large"))?;
        if sector_count == 0 || xml_offset > trailer_start || xml_end > trailer_start {
            return Err(crate::unsupported!("{name}: invalid UDIF XML or sector bounds"));
        }
        let mut xml = vec![0u8; xml_length];
        f.seek(SeekFrom::Start(xml_offset))?;
        f.read_exact(&mut xml).map_err(|_| crate::unsupported!("{name}: no blkx table"))?;
        let no_table = || crate::unsupported!("{name}: no blkx table");
        let plist = Value::from_reader(std::io::Cursor::new(&xml)).map_err(|_| no_table())?;
        let blkx = plist
            .as_dictionary()
            .and_then(|d| d.get("resource-fork"))
            .and_then(Value::as_dictionary)
            .and_then(|d| d.get("blkx"))
            .and_then(Value::as_array)
            .ok_or_else(no_table)?;
        let mut chunks = Vec::new();
        for entry in blkx {
            let Some(mish) = entry.as_dictionary().and_then(|d| d.get("Data")).and_then(Value::as_data) else { continue };
            if mish.len() < 204 || !mish.starts_with(b"mish") {
                return Err(crate::unsupported!("{name}: bad blkx entry"));
            }
            let first = be64(mish, 8);
            let base = be64(mish, 24).checked_add(data_fork)
                .ok_or_else(|| crate::unsupported!("{name}: blkx data offset overflow"))?;
            let n = be32(mish, 200) as usize;
            let table_len = n.checked_mul(40).and_then(|v| v.checked_add(204))
                .ok_or_else(|| crate::unsupported!("{name}: blkx table size overflow"))?;
            if mish.len() < table_len {
                return Err(crate::unsupported!("{name}: truncated blkx entry"));
            }
            for i in 0..n {
                let c = 204 + 40 * i;
                let kind = match be32(mish, c) {
                    0x0000_0000 | 0x0000_0002 => Kind::Zero,
                    0x0000_0001 => Kind::Raw,
                    0x8000_0004 => Kind::Adc,
                    0x8000_0005 => Kind::Zlib,
                    0x7FFF_FFFE | 0xFFFF_FFFF => continue, // comment, terminator
                    other => {
                        return Err(crate::unsupported!(
                            "{name}: chunk type 0x{other:x} (bzip2/LZFSE/LZMA) is not supported here"
                        ));
                    }
                };
                let sectors = be64(mish, c + 16);
                if sectors == 0 {
                    continue;
                }
                let sector = first.checked_add(be64(mish, c + 8))
                    .ok_or_else(|| crate::unsupported!("{name}: chunk sector overflow"))?;
                let sector_end = sector.checked_add(sectors)
                    .ok_or_else(|| crate::unsupported!("{name}: chunk sector range overflow"))?;
                let offset = base.checked_add(be64(mish, c + 24))
                    .ok_or_else(|| crate::unsupported!("{name}: chunk file offset overflow"))?;
                let length = be64(mish, c + 32);
                let file_end = offset.checked_add(length)
                    .ok_or_else(|| crate::unsupported!("{name}: chunk file range overflow"))?;
                if sector_end > sector_count || file_end > trailer_start {
                    return Err(crate::unsupported!("{name}: chunk exceeds image bounds"));
                }
                chunks.push(Chunk { kind, sector, sectors, offset, length });
            }
        }
        chunks.sort_by_key(|c| c.sector);
        Ok(UdifImage { path: path.to_path_buf(), sector_count, chunks })
    }

    fn name(&self) -> String {
        self.path.file_name().map(|n| n.to_string_lossy().into_owned()).unwrap_or_default()
    }

    /// Sectors `sector..sector + count` (zeros where no chunk covers them).
    pub fn read(&self, sector: u64, count: u64) -> Result<Vec<u8>> {
        let end = sector.checked_add(count).ok_or_else(|| crate::unsupported!("{}: sector range overflow", self.name()))?;
        if end > self.sector_count {
            return Err(crate::unsupported!("{}: read exceeds image bounds", self.name()));
        }
        let byte_len = count.checked_mul(512).and_then(|n| usize::try_from(n).ok())
            .ok_or_else(|| crate::unsupported!("{}: read is too large", self.name()))?;
        let f = File::open(&self.path).map_err(|e| crate::internal!("cannot open {}: {e}", self.path.display()))?;
        let mut out = vec![0u8; byte_len];
        for c in self.chunks.iter().filter(|c| c.sector < end && c.sector.saturating_add(c.sectors) > sector) {
            let bytes = self.decode(c, &f)?;
            let chunk_end = c.sector.checked_add(c.sectors)
                .ok_or_else(|| crate::unsupported!("{}: chunk sector range overflow", self.name()))?;
            let (from, to) = (c.sector.max(sector), chunk_end.min(end));
            let dst_start = usize::try_from((from - sector) * 512).map_err(|_| crate::unsupported!("read offset too large"))?;
            let dst_end = usize::try_from((to - sector) * 512).map_err(|_| crate::unsupported!("read offset too large"))?;
            let src_start = usize::try_from((from - c.sector) * 512).map_err(|_| crate::unsupported!("chunk offset too large"))?;
            let src_end = usize::try_from((to - c.sector) * 512).map_err(|_| crate::unsupported!("chunk offset too large"))?;
            out[dst_start..dst_end].copy_from_slice(&bytes[src_start..src_end]);
        }
        Ok(out)
    }

    /// Writes sectors `range` to `out` from its offset 0 on a few threads; zero runs are left as holes (the caller
    /// sizes the file).
    pub fn write_to(&self, out: &File, range: Range<u64>) -> Result<()> {
        if range.start > range.end || range.end > self.sector_count {
            return Err(crate::unsupported!("{}: write range exceeds image bounds", self.name()));
        }
        let f = File::open(&self.path).map_err(|e| crate::internal!("cannot open {}: {e}", self.path.display()))?;
        let work: Vec<&Chunk> = self
            .chunks
            .iter()
            .filter(|c| c.kind != Kind::Zero && c.sector < range.end && c.sector.saturating_add(c.sectors) > range.start)
            .collect();
        let workers = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(1).clamp(1, 4);
        let failed = AtomicBool::new(false);
        let error = Mutex::new(None);
        std::thread::scope(|scope| {
            for worker in 0..workers {
                let (work, f, failed, error, range) = (&work, &f, &failed, &error, range.clone());
                scope.spawn(move || {
                    let mut i = worker;
                    while i < work.len() && !failed.load(Ordering::Relaxed) {
                        let c = work[i];
                        let result = self.decode(c, f).and_then(|bytes| {
                            let (from, to) = (c.sector.max(range.start), c.sector.checked_add(c.sectors).ok_or_else(|| crate::unsupported!("{}: chunk sector range overflow", self.name()))?.min(range.end));
                            let slice = &bytes[((from - c.sector) * 512) as usize..((to - c.sector) * 512) as usize];
                            if slice.iter().any(|&b| b != 0) {
                                let offset = (from - range.start).checked_mul(512).ok_or_else(|| crate::unsupported!("{}: output offset overflow", self.name()))?;
                                posio::write_all_at(out, slice, offset)?;
                            }
                            Ok(())
                        });
                        if let Err(e) = result {
                            failed.store(true, Ordering::Relaxed);
                            error.lock().unwrap().get_or_insert(e);
                        }
                        i += workers;
                    }
                });
            }
        });
        match error.into_inner().unwrap() {
            Some(e) => Err(e),
            None => Ok(()),
        }
    }

    fn decode(&self, c: &Chunk, f: &File) -> Result<Vec<u8>> {
        let size = c.sectors.checked_mul(512).and_then(|n| usize::try_from(n).ok())
            .ok_or_else(|| crate::unsupported!("{}: chunk output is too large", self.name()))?;
        if c.kind == Kind::Zero {
            return Ok(vec![0; size]);
        }
        let input_len = usize::try_from(c.length)
            .map_err(|_| crate::unsupported!("{}: chunk input is too large", self.name()))?;
        let mut input = vec![0u8; input_len];
        posio::read_exact_at(f, &mut input, c.offset).map_err(|_| crate::unsupported!("{}: ends inside a chunk", self.name()))?;
        match c.kind {
            Kind::Raw => {
                input.resize(size, 0);
                Ok(input)
            }
            Kind::Zlib => {
                let mut out = vec![0u8; size];
                let mut z = flate2::Decompress::new(true);
                match z.decompress(&input, &mut out, flate2::FlushDecompress::Finish) {
                    Ok(flate2::Status::StreamEnd) if z.total_out() as usize == size => Ok(out),
                    _ => Err(crate::unsupported!("{}: bad zlib chunk at sector {}", self.name(), c.sector)),
                }
            }
            Kind::Adc => adc(&input, size),
            Kind::Zero => unreachable!(),
        }
    }
}

/// Apple Data Compression: runs of literals, and back-references 3-18 bytes long (2-byte form) or 4-67 long (3-byte
/// form, 16-bit distance).
pub fn adc(input: &[u8], size: usize) -> Result<Vec<u8>> {
    let mut out: Vec<u8> = Vec::with_capacity(size);
    let mut i = 0;
    while i < input.len() && out.len() < size {
        let b = input[i] as usize;
        if b & 0x80 != 0 {
            let n = (b & 0x7F) + 1;
            if i + 1 + n > input.len() {
                return Err(crate::unsupported!("bad ADC literal run"));
            }
            let take = n.min(size - out.len());
            out.extend_from_slice(&input[i + 1..i + 1 + take]);
            i += 1 + n;
            continue;
        }
        let (length, distance) = if b & 0x40 != 0 {
            if i + 2 >= input.len() {
                return Err(crate::unsupported!("bad ADC match"));
            }
            let r = ((b & 0x3F) + 4, (input[i + 1] as usize) << 8 | input[i + 2] as usize);
            i += 3;
            r
        } else {
            if i + 1 >= input.len() {
                return Err(crate::unsupported!("bad ADC match"));
            }
            let r = ((b >> 2 & 0x0F) + 3, (b & 0x03) << 8 | input[i + 1] as usize);
            i += 2;
            r
        };
        let from = out.len().checked_sub(distance + 1).ok_or_else(|| crate::unsupported!("bad ADC distance"))?;
        let take = length.min(size - out.len());
        for _ in 0..take {
            // Re-read the moving tail so overlapping LZ-style matches expand correctly.
            let next = out.len() - distance - 1;
            out.push(out[next]);
        }
    }
    out.resize(size, 0);
    Ok(out)
}

/// (byte offset, byte length) of the Apple_HFS(X) partition in an Apple Partition Map.
pub fn apm_hfs_slice(r: &[u8]) -> Result<(u64, u64)> {
    const BLOCK_SIZE: usize = 512;
    const ENTRY_SIZE: usize = 512;
    if r.len() < BLOCK_SIZE || &r[..2] != b"PM" {
        return Err(crate::unsupported!("not an Apple partition map"));
    }
    let count = be32(r, 4) as usize;
    for i in 1..=count {
        let start = i.checked_mul(ENTRY_SIZE)
            .ok_or_else(|| crate::unsupported!("APM entry offset overflow"))?;
        let end = start.checked_add(ENTRY_SIZE)
            .ok_or_else(|| crate::unsupported!("APM entry range overflow"))?;
        if end > r.len() {
            return Err(crate::unsupported!("truncated Apple partition map"));
        }
        let e = &r[start..end];
        if &e[..2] != b"PM" {
            return Err(crate::unsupported!("invalid Apple partition map entry"));
        }
        let kind = e[48..80].split(|&b| b == 0).next().unwrap_or(&[]);
        if kind == b"Apple_HFSX" || kind == b"Apple_HFS" {
            let offset = (be32(e, 8) as u64).checked_mul(BLOCK_SIZE as u64)
                .ok_or_else(|| crate::unsupported!("APM partition offset overflow"))?;
            let length = (be32(e, 12) as u64).checked_mul(BLOCK_SIZE as u64)
                .ok_or_else(|| crate::unsupported!("APM partition length overflow"))?;
            if length == 0 || offset.checked_add(length).is_none() {
                return Err(crate::unsupported!("invalid APM partition extent"));
            }
            return Ok((offset, length));
        }
    }
    Err(crate::unsupported!("no Apple_HFS(X) partition"))
}

/// (byte offset, byte length) of the Apple_HFS(X) partition in a GPT disk.
fn gpt_hfs_slice(header: &[u8], entries: &[u8]) -> Result<(u64, u64)> {
    const APPLE_HFS: [u8; 16] = [
        0x00, 0x53, 0x46, 0x48, 0x00, 0x00, 0xaa, 0x11, 0xaa, 0x11, 0x00, 0x30, 0x65, 0x43, 0xec, 0xac,
    ];
    if header.len() < 92 || &header[..8] != b"EFI PART" {
        return Err(crate::unsupported!("not a GPT header"));
    }
    let entry_size = le32(header, 84) as usize;
    let count = le32(header, 80) as usize;
    let table_len = entry_size.checked_mul(count)
        .ok_or_else(|| crate::unsupported!("GPT partition table size overflow"))?;
    if entry_size < 128 || table_len > entries.len() {
        return Err(crate::unsupported!("invalid GPT partition table"));
    }
    for i in 0..count {
        let start = i.checked_mul(entry_size).ok_or_else(|| crate::unsupported!("GPT entry offset overflow"))?;
        let end = start.checked_add(entry_size).ok_or_else(|| crate::unsupported!("GPT entry range overflow"))?;
        let e = &entries[start..end];
        if e[..16] == APPLE_HFS {
            let first = le64(e, 32);
            let last = le64(e, 40);
            if last < first {
                return Err(crate::unsupported!("invalid GPT partition extent"));
            }
            let offset = first.checked_mul(512).ok_or_else(|| crate::unsupported!("GPT partition offset overflow"))?;
            let sectors = last.checked_sub(first).and_then(|n| n.checked_add(1))
                .ok_or_else(|| crate::unsupported!("GPT partition length overflow"))?;
            let length = sectors.checked_mul(512).ok_or_else(|| crate::unsupported!("GPT partition length overflow"))?;
            if length == 0 || offset.checked_add(length).is_none() {
                return Err(crate::unsupported!("invalid GPT partition extent"));
            }
            return Ok((offset, length));
        }
    }
    Err(crate::unsupported!("no Apple_HFS(X) partition in GPT"))
}

/// The raw HFS+ volume out of a rootfs DMG (straight from the UDIF chunks); a source that already is a bare HFS
/// volume is copied as is.
pub fn extract_rootfs(dmg: &Path, out: &Path) -> Result<()> {
    let mut signature = [0u8; 2];
    if let Ok(f) = File::open(dmg) {
        if posio::read_exact_at(&f, &mut signature, 1024).is_ok() && (&signature == b"H+" || &signature == b"HX") {
            let _ = std::fs::remove_file(out);
            std::fs::copy(dmg, out)?;
            return Ok(());
        }
    }
    let image = UdifImage::open(dmg)?;
    // A plain HFS+ volume inside a UDIF (no Apple partition map): 10.3.4's rootfs is one, and its
    // volume can start after a leading zero block or a GPT/APM, so find the HFS signature at the
    // first sector whose +1024 bytes are H+/HX.
    let probe_sectors = image.sector_count.min(4096);
    let head = image.read(0, probe_sectors)?;
    for sector in 0..usize::try_from(probe_sectors).unwrap_or(0) {
        let at = sector * 512 + 1024;
        if at + 2 > head.len() {
            break;
        }
        if &head[at..at + 2] == b"H+" || &head[at..at + 2] == b"HX" {
            let _ = std::fs::remove_file(out);
            let file = posio::create_sparse(out)?;
            let length = (image.sector_count - sector as u64) * 512;
            file.set_len(length)
                .map_err(|e| crate::internal!("cannot size {}: {e}", out.display()))?;
            image.write_to(&file, sector as u64..image.sector_count)?;
            return Ok(());
        }
    }
    let (off, len) = match apm_hfs_slice(&image.read(0, 64)?) {
        Ok(slice) => slice,
        Err(_) => {
            let header = image.read(1, 1)?;
            let entries_lba = le64(&header, 72);
            let count = le32(&header, 80).max(1) as u64;
            let entry_size = le32(&header, 84).max(128) as u64;
            let table_bytes = count.checked_mul(entry_size)
                .ok_or_else(|| crate::unsupported!("GPT partition table size overflow"))?;
            let sectors = table_bytes.div_ceil(512);
            let entries = image.read(entries_lba, sectors)?;
            gpt_hfs_slice(&header, &entries)?
        }
    };
    let end = off.checked_add(len).ok_or_else(|| crate::unsupported!("partition extent overflow"))?;
    let image_bytes = image.sector_count.checked_mul(512).ok_or_else(|| crate::unsupported!("image size overflow"))?;
    if len == 0 || end > image_bytes || off % 512 != 0 || len % 512 != 0 {
        return Err(crate::unsupported!("partition extent exceeds image bounds"));
    }
    let _ = std::fs::remove_file(out);
    let file = posio::create_sparse(out)?;
    file.set_len(len).map_err(|e| crate::internal!("cannot size {}: {e}", out.display()))?;
    image.write_to(&file, off / 512..end / 512)
}


#[cfg(test)]
mod adc_tests {
    use super::{adc, UdifImage};
    use std::path::PathBuf;

    #[test]
    fn parses_standard_512_byte_apple_partition_map_entries() {
        let mut map = vec![0u8; 3 * 512];
        map[0..2].copy_from_slice(b"PM");
        map[4..8].copy_from_slice(&2u32.to_be_bytes());
        let entry = &mut map[512..1024];
        entry[0..2].copy_from_slice(b"PM");
        entry[8..12].copy_from_slice(&40u32.to_be_bytes());
        entry[12..16].copy_from_slice(&120u32.to_be_bytes());
        entry[48..58].copy_from_slice(b"Apple_HFS");
        assert_eq!(super::apm_hfs_slice(&map).unwrap(), (40 * 512, 120 * 512));
    }

    #[test]
    fn read_rejects_ranges_beyond_image_before_opening_source() {
        let image = UdifImage {
            path: PathBuf::from("nonexistent-udif-test-image"),
            sector_count: 8,
            chunks: Vec::new(),
        };
        assert!(image.read(7, 2).is_err());
        assert!(image.read(u64::MAX, 2).is_err());
    }

    #[test]
    fn literal_run_is_capped_at_requested_output_size() {
        // Three literal bytes, but the caller requests only two output bytes.
        assert_eq!(adc(&[0x82, b'A', b'B', b'C'], 2).unwrap(), b"AB");
    }

    #[test]
    fn overlapping_match_is_capped_at_requested_output_size() {
        // Emit "A", then repeat the previous byte for a 3-byte match.
        assert_eq!(adc(&[0x80, b'A', 0x00, 0x00], 3).unwrap(), b"AAA");
    }

    #[test]
    fn short_stream_is_zero_padded_to_requested_output_size() {
        assert_eq!(adc(&[0x80, b'A'], 3).unwrap(), b"A\0\0");
    }
}
