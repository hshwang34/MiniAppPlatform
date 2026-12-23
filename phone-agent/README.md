# The assistant on the phone

An agent of our own, with a small model that runs on the phone. So far there is only its first test.

`eval/` has 30 requests. Each comes with five tools, as if a search had already found them. An answer is graded in
three steps: was the right tool **chosen** (or rightly none), is the call **valid**, and are the values **right**.
Eight requests must not lead to a call.

```
cd phone-agent/eval && python3 test_grade.py
```

This checks the grading, and shows what plain word matching reaches without a model: 1 of 30. No model has been run
yet. The candidates are in decision D-040. The tests are small, in English and written by us, so they can show that
a model is not good enough, but not that it is.
