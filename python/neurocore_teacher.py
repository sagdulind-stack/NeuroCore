"""NeuroCore's trusted Python teaching coordinator.

Qwen creates lesson content; the separate neurocore_teacher_service.py synthesizes
that text to PCM and relays it directly to the native AuditoryEncoder input. No
speaker or physical microphone is part of this teacher-to-brain path. Qwen is not
the authority that declares NeuroCore has learned.
No third-party Python packages are required.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from typing import Any, Callable, Mapping, Protocol, Sequence
import json
import math


ACTIONS = ("explain", "worked_example", "guided_practice",
           "independent_test", "spaced_review", "simplify")


@dataclass(frozen=True)
class LearningMode:
    strategy: str = "text_first"
    initial_mode: str = "text"
    text_unlock: Mapping[str, Any] = field(default_factory=dict)

    @classmethod
    def from_track(cls, track: Mapping[str, Any]) -> "LearningMode":
        raw = track.get("learning_mode") or {}
        return cls(
            strategy=str(raw.get("strategy", "text_first")),
            initial_mode=str(raw.get("initial_mode", "text")),
            text_unlock=raw.get("text_unlock") or {},
        )


@dataclass
class MasteryEvidence:
    completed_stages: set[str] = field(default_factory=set)
    successful_evaluations: set[str] = field(default_factory=set)
    unseen_examples_passed: bool = False
    delayed_recall_passed: bool = False
    multiple_speakers_passed: bool = False
    user_verified: bool = False


class NeuroCoreAudioAdapter(Protocol):
    def consume_audio_events(self, frames: Sequence[Sequence[float]]) -> Mapping[str, Any]: ...
    def speak_text(self, text: str, language: str = "ru-RU") -> bool: ...


class QwenContentAdapter(Protocol):
    def generate(self, prompt: str) -> str: ...


class TeachingPolicyNetwork:
    """Small 8-16-6 MLP: chooses pedagogy, never generates language."""

    def __init__(self, model: Mapping[str, Any]):
        if model.get("purpose") != "select_next_pedagogical_action_only":
            raise ValueError("Unexpected teacher model purpose")
        if model.get("pretrained_weights"):
            raise ValueError("Pretrained policy weights are not accepted")
        architecture = model.get("architecture") or {}
        if (architecture.get("input"), architecture.get("hidden"), architecture.get("output")) != (8, 16, 6):
            raise ValueError("Expected 8-16-6 teaching policy")
        self.model = model

    @classmethod
    def from_json(cls, path: str) -> "TeachingPolicyNetwork":
        with open(path, "r", encoding="utf-8") as stream:
            return cls(json.load(stream))

    def choose(self, signals: Sequence[float]) -> str:
        if len(signals) != 8:
            raise ValueError("Teaching policy expects eight signals")
        x = [min(1.0, max(0.0, float(v))) if math.isfinite(float(v)) else 0.0 for v in signals]
        weights = self.model["weights"]
        w1, b1 = weights["w1"], weights["b1"]
        w2, b2 = weights["w2"], weights["b2"]
        hidden = []
        for h in range(16):
            z = float(b1[h]) + sum(x[i] * float(w1[i][h]) for i in range(8))
            hidden.append(math.tanh(z))
        logits = [float(b2[o]) + sum(hidden[h] * float(w2[h][o]) for h in range(16))
                  for o in range(6)]
        if not all(math.isfinite(v) for v in logits):
            raise ValueError("Non-finite policy output")
        return ACTIONS[max(range(6), key=lambda i: logits[i])]


class VoiceLessonCoordinator:
    """Coordinates NeuroCore audio events, the policy network and Qwen lesson content."""

    def __init__(self, policy: TeachingPolicyNetwork,
                 audio: NeuroCoreAudioAdapter, qwen: QwenContentAdapter):
        self.policy = policy
        self.audio = audio
        self.qwen = qwen

    @staticmethod
    def text_mode_unlocked(mode: LearningMode, evidence: MasteryEvidence) -> bool:
        gate = mode.text_unlock
        if mode.strategy != "voice_first" or gate.get("policy") != "mastery_gated":
            return True
        stages = set(gate.get("required_stage_ids") or ())
        evaluations = set(gate.get("required_evaluations") or ())
        return (
            stages.issubset(evidence.completed_stages)
            and evaluations.issubset(evidence.successful_evaluations)
            and (not gate.get("require_unseen_examples") or evidence.unseen_examples_passed)
            and (not gate.get("require_delayed_recall") or evidence.delayed_recall_passed)
            and (not gate.get("require_multiple_speakers") or evidence.multiple_speakers_passed)
            and (not gate.get("require_user_verified_assessment") or evidence.user_verified)
        )

    def process_voice_turn(self, frames: Sequence[Sequence[float]],
                           lesson_context: Mapping[str, Any]) -> Mapping[str, Any]:
        # Only NeuroCore's native audio adapter may produce perception evidence.
        perception = dict(self.audio.consume_audio_events(frames))
        perception["evidence_source"] = "neurocore_audio"
        prompt = self._qwen_prompt(perception, lesson_context)
        explanation = self.qwen.generate(prompt).strip()
        if not explanation:
            raise RuntimeError("Qwen returned an empty lesson explanation")
        spoken = bool(self.audio.speak_text(explanation, "ru-RU"))
        return {
            "perception": perception,
            "teacher_explanation": explanation,
            "spoken_by_neurocore_output": spoken,
            "mastery_awarded": False,
            "note": "A teacher turn is not proof of learning; run an independent blind evaluation.",
        }

    def choose_next_action(self, signals: Sequence[float]) -> str:
        return self.policy.choose(signals)

    @staticmethod
    def _qwen_prompt(perception: Mapping[str, Any],
                     context: Mapping[str, Any]) -> str:
        # Never pass a hidden transcript as the ground-truth perception result.
        safe_perception = {
            key: value for key, value in perception.items()
            if key not in {"transcript", "recognized_text", "ground_truth_text"}
        }
        return (
            "Ты помощник Python-учителя NeuroCore. Подготовь короткое устное объяснение "
            "или упражнение на русском. Не утверждай, что NeuroCore понял звук, только "
            "потому что существует транскрипт. Используй акустические признаки и цель урока.\n"
            f"Контекст урока: {json.dumps(dict(context), ensure_ascii=False)}\n"
            f"Аудиособытия NeuroCore: {json.dumps(safe_perception, ensure_ascii=False)}"
        )


def select_learning_mode(track: Mapping[str, Any],
                         evidence: MasteryEvidence) -> str:
    mode = LearningMode.from_track(track)
    if mode.strategy == "voice_first":
        return "text" if VoiceLessonCoordinator.text_mode_unlocked(mode, evidence) else "voice"
    return mode.initial_mode if mode.initial_mode in {"voice", "text", "multimodal"} else "text"
