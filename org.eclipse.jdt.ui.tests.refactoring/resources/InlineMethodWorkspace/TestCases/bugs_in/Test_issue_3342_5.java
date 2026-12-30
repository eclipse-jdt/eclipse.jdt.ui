package bugs_in;

public class Test_issue_3342_5 {
	static class A {
		private A() {
		}

		static A create() {
			return new A();
		}
	}

	static class Sub extends A {
		A run() {
			return /*]*/create/*[*/();
		}
	}
}
