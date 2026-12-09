package in.buddyai.assistant.core.memory;

import static org.assertj.core.api.Assertions.assertThat;

import ai.onnxruntime.OnnxTensor;
import ai.onnxruntime.OrtEnvironment;
import ai.onnxruntime.OrtSession;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * CP-P1-03: the onnxruntime native library loads on this runner and runs a one-operator model.
 * {@code onnx/relu.onnx} is a hand-encoded ModelProto (opset 13): {@code y = Relu(x)}, x and y float[4].
 */
class OnnxRuntimeLoadTest {

  @Test
  void createsAnEnvironmentAndRunsAOneOperatorModel() throws Exception {
    byte[] model;
    try (var in = getClass().getResourceAsStream("/onnx/relu.onnx")) {
      assertThat(in).as("relu.onnx on the classpath").isNotNull();
      model = in.readAllBytes();
    }
    OrtEnvironment env = OrtEnvironment.getEnvironment();
    try (OrtSession.SessionOptions options = new OrtSession.SessionOptions();
        OrtSession session = env.createSession(model, options);
        OnnxTensor input = OnnxTensor.createTensor(env, new float[] {-1f, 2f, -3f, 4f});
        OrtSession.Result result = session.run(Map.of("x", input))) {
      float[] y = (float[]) result.get(0).getValue();
      assertThat(y).containsExactly(0f, 2f, 0f, 4f);
    }
  }
}
