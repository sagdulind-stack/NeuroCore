import unittest

from neurocore_teacher import (
    LearningMode, MasteryEvidence, TeachingPolicyNetwork,
    VoiceLessonCoordinator, select_learning_mode,
)


class FakeAudio:
    def consume_audio_events(self, frames):
        return {"features": {"energy": 0.4}, "transcript": "hidden answer"}
    def speak_text(self, text, language="ru-RU"):
        self.last_text = text
        return True


class FakeQwen:
    def generate(self, prompt):
        self.last_prompt = prompt
        return "Послушай звук и сравни его с предыдущим."


def zero_policy():
    return {
        "purpose": "select_next_pedagogical_action_only",
        "pretrained_weights": False,
        "architecture": {"input": 8, "hidden": 16, "output": 6},
        "weights": {
            "w1": [[0.0] * 16 for _ in range(8)],
            "b1": [0.0] * 16,
            "w2": [[0.0] * 6 for _ in range(16)],
            "b2": [0.0] * 6,
        },
    }


class TeacherRuntimeTests(unittest.TestCase):
    def setUp(self):
        self.track = {
            "learning_mode": {
                "strategy": "voice_first",
                "initial_mode": "voice",
                "text_unlock": {
                    "policy": "mastery_gated",
                    "required_stage_ids": ["S0", "S1"],
                    "required_evaluations": ["blind_audio"],
                    "require_unseen_examples": True,
                    "require_delayed_recall": True,
                    "require_multiple_speakers": True,
                    "require_user_verified_assessment": True,
                },
            }
        }

    def test_text_stays_locked_until_all_evidence_passes(self):
        evidence = MasteryEvidence(
            completed_stages={"S0", "S1"},
            successful_evaluations={"blind_audio"},
            unseen_examples_passed=True,
            delayed_recall_passed=True,
            multiple_speakers_passed=False,
            user_verified=True,
        )
        self.assertEqual(select_learning_mode(self.track, evidence), "voice")
        evidence.multiple_speakers_passed = True
        self.assertEqual(select_learning_mode(self.track, evidence), "voice")

    def test_text_unlocks_only_after_all_required_checks(self):
        evidence = MasteryEvidence(
            completed_stages={"S0", "S1"},
            successful_evaluations={"blind_audio"},
            unseen_examples_passed=True,
            delayed_recall_passed=True,
            multiple_speakers_passed=True,
            user_verified=True,
        )
        self.assertEqual(select_learning_mode(self.track, evidence), "voice")
        # Voice-first track remains voice as the selected default; text is merely unlocked.
        mode = LearningMode.from_track(self.track)
        self.assertTrue(VoiceLessonCoordinator.text_mode_unlocked(mode, evidence))

    def test_qwen_transcript_does_not_become_perception_evidence(self):
        audio, qwen = FakeAudio(), FakeQwen()
        teacher = VoiceLessonCoordinator(TeachingPolicyNetwork(zero_policy()), audio, qwen)
        result = teacher.process_voice_turn([[0.1, 0.2]], {"stage": "S0"})
        self.assertEqual(result["perception"]["evidence_source"], "neurocore_audio")
        self.assertNotIn("hidden answer", qwen.last_prompt)
        self.assertFalse(result["mastery_awarded"])
        self.assertTrue(result["spoken_by_neurocore_output"])

    def test_policy_selects_a_valid_teaching_action(self):
        policy = TeachingPolicyNetwork(zero_policy())
        self.assertEqual(policy.choose([0.0] * 8), "explain")

    def test_invalid_policy_shape_is_rejected(self):
        model = zero_policy()
        model["architecture"]["input"] = 9
        with self.assertRaises(ValueError):
            TeachingPolicyNetwork(model)


if __name__ == "__main__":
    unittest.main()
