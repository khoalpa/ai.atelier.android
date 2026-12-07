"""Export and verify the ZITS++ edge/line stage. This is not the full inpainting model."""

import argparse
import hashlib
import importlib
from pathlib import Path
import sys
import tempfile


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--source", type=Path, required=True, help="Local checkout of ewrfcas/ZITS-PlusPlus")
    parser.add_argument("--checkpoint", type=Path, required=True, help="Official model_512/models/last.ckpt")
    parser.add_argument("--output", type=Path, required=True, help="Destination for the structure-only ONNX graph")
    parser.add_argument("--android-reference", type=Path, help="Write PyTorch reference for the Android instrumentation test")
    return parser.parse_args()


def file_hash(path):
    digest = hashlib.sha256()
    with path.open("rb") as stream:
        for block in iter(lambda: stream.read(1024 * 1024), b""):
            digest.update(block)
    return digest.hexdigest()


def main():
    args = arguments()
    source = args.source.resolve()
    checkpoint = args.checkpoint.resolve()
    output = args.output.resolve()
    config = source / "configs" / "config_zitspp_finetune.yml"
    for path in (config, checkpoint):
        if not path.is_file():
            raise SystemExit(f"Required file missing: {path}")
    if output.suffix.lower() != ".onnx" or output.exists():
        raise SystemExit("Choose a new output filename ending in .onnx")
    reference_path = args.android_reference.resolve() if args.android_reference else None
    if reference_path is not None and (reference_path.exists() or reference_path == output):
        raise SystemExit("Choose a separate, new reference filename")

    import numpy as np
    import onnx
    import onnxruntime as ort
    import torch
    import yaml

    with config.open(encoding="utf-8") as stream:
        class_path = yaml.safe_load(stream)["edgeline_tsr_class"]
    module_name, class_name = class_path.rsplit(".", 1)
    sys.path.insert(0, str(source))
    network = getattr(importlib.import_module(module_name), class_name)()
    saved = torch.load(checkpoint, map_location="cpu", weights_only=True)
    state = saved.get("state_dict", saved)
    prefix = "edgeline_tsr."
    structure_state = {key[len(prefix):]: value for key, value in state.items() if key.startswith(prefix)}
    if not structure_state:
        raise SystemExit("No edgeline_tsr weights found in the checkpoint")
    network.load_state_dict(structure_state, strict=True)
    del saved, state, structure_state

    class StructureStage(torch.nn.Module):
        def __init__(self, model):
            super().__init__()
            self.model = model

        def forward(self, image, line, mask):
            return self.model(image, line, masks=mask)

    stage = StructureStage(network).eval()
    side = 256
    # Exact binary fractions let the Android test recreate the same RGB tensor.
    image = ((torch.arange(3 * side * side) % 97 - 48).float() / 64).reshape(1, 3, side, side)
    line = torch.zeros((1, 1, side, side))
    line[:, :, ::16, :] = 1
    line[:, :, :, ::16] = 1
    mask = torch.zeros_like(line)
    mask[:, :, 88:168, 72:184] = 1
    names = ["image", "line", "mask"]
    output_names = ["edge_prediction", "line_prediction"]
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(dir=output.parent) as scratch:
        temporary = Path(scratch) / "structure.onnx"
        reference_values = []
        with torch.inference_mode():
            torch.onnx.export(
                stage, (image, line, mask), str(temporary),
                input_names=names, output_names=output_names,
                opset_version=17, dynamo=False, external_data=False,
            )
            onnx.checker.check_model(str(temporary))
            session = ort.InferenceSession(str(temporary), providers=["CPUExecutionProvider"])
            for trial_mask in (mask, torch.roll(mask, shifts=(32, -24), dims=(2, 3))):
                inputs = (image, line, trial_mask)
                expected = stage(*inputs)
                actual = session.run(output_names, dict(zip(names, (tensor.numpy() for tensor in inputs))))
                for label, reference, prediction in zip(output_names, expected, actual):
                    np.testing.assert_allclose(prediction, reference.numpy(), rtol=1e-3, atol=1e-4,
                                               err_msg=f"PyTorch versus ONNX mismatch for {label}")
                    if reference_path is not None:
                        if tuple(reference.shape) != (1, 1, side, side):
                            raise RuntimeError(f"Unexpected Android reference shape for {label}: {reference.shape}")
                        reference_values.append(reference.numpy().astype("<f4", copy=False).tobytes())
            del session
        temporary.rename(output)
    if reference_path is not None:
        with reference_path.open("xb") as stream:
            for values in reference_values:
                stream.write(values)
    print(f"Structure-only graph: {output}")
    print(f"Checkpoint SHA-256: {file_hash(checkpoint)}")
    print(f"ONNX SHA-256: {file_hash(output)}")


if __name__ == "__main__":
    main()
