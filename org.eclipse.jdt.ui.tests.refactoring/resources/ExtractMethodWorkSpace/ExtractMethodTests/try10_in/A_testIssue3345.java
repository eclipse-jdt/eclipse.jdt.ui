package try10_in;

public class A_testIssue3345 {

	static void work() {
		/*]*/class Token {
			@Override
			public String toString() {
				return "token";
			}
		}
		var result = new Token();/*[*/
		System.out.println(result);
	}
}
