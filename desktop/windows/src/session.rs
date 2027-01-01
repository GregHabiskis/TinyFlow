// SPDX-License-Identifier: GPL-3.0-or-later
use std::time::{Duration, Instant};

#[derive(Clone, Copy, Debug, Default, Eq, PartialEq)]
pub enum RecordingLimit {
    #[default]
    Five,
    Fifteen,
    Thirty,
    Unlimited,
}

impl RecordingLimit {
    pub const OPTIONS: [(Self, &str); 4] = [
        (Self::Five, "5 minutes"),
        (Self::Fifteen, "15 minutes"),
        (Self::Thirty, "30 minutes"),
        (Self::Unlimited, "Unlimited"),
    ];

    pub fn from_minutes(value: Option<u64>) -> Self {
        match value {
            Some(15) => Self::Fifteen,
            Some(30) => Self::Thirty,
            Some(0) => Self::Unlimited,
            _ => Self::Five,
        }
    }

    pub fn minutes(self) -> u64 {
        match self {
            Self::Five => 5,
            Self::Fifteen => 15,
            Self::Thirty => 30,
            Self::Unlimited => 0,
        }
    }

    pub fn deadline(self, started: Instant) -> Option<Instant> {
        (self != Self::Unlimited).then(|| started + Duration::from_secs(self.minutes() * 60))
    }
}

#[derive(Clone, Copy, Debug, Eq, PartialEq)]
pub enum End {
    Finished,
    Limit,
    Overload,
}

impl End {
    pub fn requested(deadline: Option<Instant>, now: Instant, finish: bool) -> Option<Self> {
        if deadline.is_some_and(|deadline| now >= deadline) {
            Some(Self::Limit)
        } else if finish {
            Some(Self::Finished)
        } else {
            None
        }
    }

    pub fn recovery_message(self) -> Option<&'static str> {
        match self {
            Self::Finished => None,
            Self::Limit => Some("Recording limit reached"),
            Self::Overload => Some("Recognition fell behind — partial transcript"),
        }
    }
}

#[cfg(test)]
mod tests {
    use super::*;

    #[test]
    fn saved_limits_round_trip_and_invalid_values_default_to_five() {
        assert_eq!(RecordingLimit::from_minutes(None), RecordingLimit::Five);
        assert_eq!(RecordingLimit::from_minutes(Some(10)), RecordingLimit::Five);
        let started = Instant::now();
        for (limit, minutes) in RecordingLimit::OPTIONS.map(|(limit, _)| (limit, limit.minutes())) {
            assert_eq!(RecordingLimit::from_minutes(Some(minutes)), limit);
            assert_eq!(
                limit.deadline(started),
                (minutes > 0).then(|| started + Duration::from_secs(minutes * 60))
            );
        }
    }

    #[test]
    fn deadline_wins_over_finish_and_only_manual_finish_skips_recovery() {
        let now = Instant::now();
        let deadline = now + Duration::from_secs(1);
        assert_eq!(End::requested(Some(deadline), now, false), None);
        assert_eq!(
            End::requested(Some(deadline), now, true),
            Some(End::Finished)
        );
        assert_eq!(
            End::requested(Some(deadline), deadline, true),
            Some(End::Limit)
        );
        assert_eq!(End::requested(None, deadline, false), None);
        assert!(End::Finished.recovery_message().is_none());
        assert!(End::Limit.recovery_message().is_some());
        assert!(End::Overload.recovery_message().is_some());
    }
}
