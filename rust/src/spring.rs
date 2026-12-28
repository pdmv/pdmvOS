//! Analytical damped harmonic oscillator: frame-rate independent and interruptible.

#[derive(Clone, Copy, Debug, PartialEq)]
pub struct Spring {
    pub value: f32,
    pub target: f32,
    pub velocity: f32,
    pub stiffness: f32,
    pub damping: f32,
}

impl Spring {
    #[inline]
    pub const fn new(start: f32, stiffness: f32, damping: f32) -> Self {
        Self {
            value: start,
            target: start,
            velocity: 0.0,
            stiffness,
            damping,
        }
    }

    #[inline]
    pub fn set_dynamics(&mut self, next_stiffness: f32, next_damping: f32) {
        self.stiffness = next_stiffness;
        self.damping = next_damping;
    }

    #[inline]
    pub fn aim(&mut self, next: f32) {
        self.target = next;
    }

    #[inline]
    pub fn aim_with(&mut self, next: f32, next_stiffness: f32, next_damping: f32) {
        self.stiffness = next_stiffness;
        self.damping = next_damping;
        self.target = next;
    }

    #[inline]
    pub fn busy(&self) -> bool {
        self.value != self.target || self.velocity != 0.0
    }

    pub fn update(&mut self, dt: f32) -> bool {
        if self.value == self.target && self.velocity == 0.0 {
            return false;
        }
        if dt <= 0.0 {
            return self.busy();
        }
        let (next_val, next_vel) = step_spring(
            self.value,
            self.target,
            self.velocity,
            self.stiffness,
            self.damping,
            dt,
        );
        self.value = next_val;
        self.velocity = next_vel;
        self.busy()
    }
}

// Every UI spring in a frame shares dt and many share their dynamics. Cache
// only the transcendental coefficients; x/v/target remain private to each spring.
// Fixed thread-local storage needs no locks or allocation and never quantizes dt.
#[derive(Clone, Copy)]
enum Coefficients {
    Under {
        gamma: f64,
        w: f64,
        e: f64,
        cs: f64,
        sn: f64,
    },
    Over {
        r1: f64,
        r2: f64,
        e1: f64,
        e2: f64,
    },
    Critical {
        gamma: f64,
        e: f64,
        t: f64,
    },
}
impl Coefficients {
    fn compute(stiffness: f32, damping: f32, dt: f32) -> Self {
        let t = 0.25f64.min(dt as f64);
        let gamma = (damping as f64) * 0.5;
        let w0 = (stiffness as f64).sqrt();
        if gamma < w0 - 1e-5 {
            let w = (w0 * w0 - gamma * gamma).sqrt();
            Self::Under {
                gamma,
                w,
                e: (-gamma * t).exp(),
                cs: (w * t).cos(),
                sn: (w * t).sin(),
            }
        } else if gamma > w0 + 1e-5 {
            let s = (gamma * gamma - w0 * w0).sqrt();
            let r1 = -gamma + s;
            let r2 = -gamma - s;
            Self::Over {
                r1,
                r2,
                e1: (r1 * t).exp(),
                e2: (r2 * t).exp(),
            }
        } else {
            Self::Critical {
                gamma,
                e: (-gamma * t).exp(),
                t,
            }
        }
    }
    #[inline]
    fn advance(self, x: f64, v: f64) -> (f64, f64) {
        match self {
            Self::Under {
                gamma,
                w,
                e,
                cs,
                sn,
            } => {
                let a = x;
                let b = (v + gamma * x) / w;
                (
                    e * (a * cs + b * sn),
                    e * ((b * w - gamma * a) * cs + (-a * w - gamma * b) * sn),
                )
            }
            Self::Over { r1, r2, e1, e2 } => {
                let c1 = (v - r2 * x) / (r1 - r2);
                let c2 = x - c1;
                (c1 * e1 + c2 * e2, r1 * c1 * e1 + r2 * c2 * e2)
            }
            Self::Critical { gamma, e, t } => {
                let b = v + gamma * x;
                (e * (x + b * t), e * (v - gamma * b * t))
            }
        }
    }
}
const EMPTY_COEFFICIENTS: Coefficients = Coefficients::Critical {
    gamma: 0.0,
    e: 1.0,
    t: 0.0,
};
struct StepCache {
    dt: u32,
    len: usize,
    next: usize,
    keys: [(u32, u32); 32],
    values: [Coefficients; 32],
}
impl StepCache {
    const fn new() -> Self {
        Self {
            dt: 0,
            len: 0,
            next: 0,
            keys: [(0, 0); 32],
            values: [EMPTY_COEFFICIENTS; 32],
        }
    }
    fn get(&mut self, k: f32, d: f32, dt: f32) -> Coefficients {
        let time = dt.to_bits();
        if self.dt != time {
            self.dt = time;
            self.len = 0;
            self.next = 0;
        }
        let key = (k.to_bits(), d.to_bits());
        for i in 0..self.len {
            if self.keys[i] == key {
                return self.values[i];
            }
        }
        let value = Coefficients::compute(k, d, dt);
        let i = if self.len < 32 {
            let i = self.len;
            self.len += 1;
            i
        } else {
            let i = self.next;
            self.next = (self.next + 1) % 32;
            i
        };
        self.keys[i] = key;
        self.values[i] = value;
        value
    }
}
thread_local! {static STEP_CACHE:std::cell::RefCell<StepCache>=const {std::cell::RefCell::new(StepCache::new())};}

/// Pure function advancing `(value, velocity)` for one elapsed interval `dt`.
#[inline]
pub fn step_spring(
    value: f32,
    target: f32,
    velocity: f32,
    stiffness: f32,
    damping: f32,
    dt: f32,
) -> (f32, f32) {
    if value == target && velocity == 0.0 {
        return (value, 0.0);
    }
    if dt <= 0.0 {
        return (value, velocity);
    }
    let x = (value - target) as f64;
    let v = velocity as f64;
    let coefficients = STEP_CACHE.with(|cache| cache.borrow_mut().get(stiffness, damping, dt));
    let (nx, nv) = coefficients.advance(x, v);
    let next_value = target + (nx as f32);
    let next_velocity = nv as f32;
    if (next_value - target).abs() < 0.0005 && next_velocity.abs() < 0.012 {
        (target, 0.0)
    } else {
        (next_value, next_velocity)
    }
}

#[inline]
pub fn pack_f32_pair(a: f32, b: f32) -> i64 {
    (((a.to_bits() as u64) << 32) | (b.to_bits() as u64)) as i64
}

#[cfg(test)]
mod cache_tests {
    use super::*;
    #[test]
    fn coefficients_remain_exact_across_keys_eviction_and_jitter() {
        let mut cache = StepCache::new();
        for (k, d) in [
            (400.0, 28.0),
            (400.0, 28.0),
            (400.0, 40.0),
            (440.0, 28.0),
            (400.0, 28.0),
        ] {
            for (x, v) in [(-0.71, 12.5), (0.12, -3.7)] {
                assert_eq!(
                    cache.get(k, d, 1.0 / 120.0).advance(x, v),
                    Coefficients::compute(k, d, 1.0 / 120.0).advance(x, v)
                );
            }
        }
        for dt in [
            1.0 / 30.0,
            1.0 / 60.0,
            1.0 / 120.0,
            0.14,
            0.25,
            1.0 / 144.0,
            1.0 / 60.0,
        ] {
            for pass in 0..3 {
                for i in 0..80 {
                    let k = 80.0 + (i % 40) as f32 * 10.0;
                    let d = if pass == 0 {
                        2.0 * k.sqrt()
                    } else {
                        8.0 + i as f32
                    };
                    let actual = cache.get(k, d, dt).advance(-0.71, 12.5);
                    let expected = Coefficients::compute(k, d, dt).advance(-0.71, 12.5);
                    assert_eq!(actual, expected);
                    assert!(cache.len <= 32);
                }
            }
        }
        let a = cache.get(400.0, 28.0, 1.0 / 120.0).advance(1.0, 0.0);
        let b = cache.get(400.0, 28.0, 1.0 / 60.0).advance(1.0, 0.0);
        assert_ne!(a, b);
    }
}
