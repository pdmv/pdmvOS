//! Bounded receiver display and standard codec scheduling hints, not authentication metadata.
#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub(super) struct DisplayProfile {
    pub(super) width: u32,
    pub(super) height: u32,
    pub(super) fps: u32,
    pub(super) low_latency: bool,
}
impl Default for DisplayProfile {
    fn default() -> Self { Self { width: 1920, height: 1080, fps: 60, low_latency: false } }
}
impl DisplayProfile {
    pub(super) fn checked(size: [i32; 3], low_latency: bool) -> Self {
        if !(320..=3840).contains(&size[0]) || !(240..=2160).contains(&size[1]) || !(1..=60).contains(&size[2]) {
            return Self::default();
        }
        Self { width: size[0] as u32, height: size[1] as u32, fps: size[2] as u32, low_latency }
    }
}
#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn bounded_display_profiles_preserve_verified_uhd() {
        let uhd=DisplayProfile::checked([3840,2160,60],true);
        assert_eq!((uhd.width,uhd.height,uhd.fps,uhd.low_latency),(3840,2160,60,true));
        for invalid in [[0,2160,60],[3840,-1,60],[7680,4320,60],[1920,1080,120],[1920,1080,0]] {
            assert_eq!(DisplayProfile::checked(invalid,true),DisplayProfile::default());
        }
        assert_eq!(DisplayProfile::checked([2560,1440,30],false).fps,30);
    }
}
